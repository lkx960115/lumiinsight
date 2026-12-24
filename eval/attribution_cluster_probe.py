"""归因聚簇探针 v3：可插拔 embedding 通道 + 合并式聚类 + 质量指标。

与 offline_attribution_probe.py 的区别：
- 旧探针：字面 bigram 相似度，用于证明「字面聚类不可用」。
- 本探针：面向向量通道，验证「语义归并能否把碎片度压到 <=2」。

通道（--embed）：
  oracle  用预期类别合成理想相似度（同类高、异类低），仅用于验证聚类算法与阈值，
          不代表向量质量。
  qdrant  从已在运行的 qdrant 集合拉取真实向量，用于验证通道连通性与相似度尺度。
  http    调 OpenAI 兼容 /embeddings，配置从环境变量读取（不落盘、不入库）：
            LUMI_EMBED_BASE_URL / LUMI_EMBED_MODEL / LUMI_EMBED_API_KEY

用法：
    python3 eval/attribution_cluster_probe.py --embed oracle --sweep
    python3 eval/attribution_cluster_probe.py --embed qdrant --project 2
    python3 eval/attribution_cluster_probe.py --embed http --tau 0.80
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import os
import random
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CSV = ROOT / "eval/fixtures/attribution-diversity.csv"


def load_rows(path: Path) -> list[dict]:
    return list(csv.DictReader(path.read_text(encoding="utf-8-sig").splitlines()))


def cosine(a: list[float], b: list[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(x * x for x in b))
    if na == 0 or nb == 0:
        return 0.0
    return dot / (na * nb)


# ------------------------------- 通道 ---------------------------------

def embed_oracle(texts: list[str], labels: list[str], seed: int) -> list[list[float]]:
    """合成向量：同类方向接近、异类方向分离。只用于验证聚类算法。"""
    rng = random.Random(seed)
    groups = sorted(set(labels))
    base = {g: [rng.gauss(0, 1) for _ in range(24)] for g in groups}
    for vec in base.values():
        norm = math.sqrt(sum(x * x for x in vec)) or 1.0
        for i in range(len(vec)):
            vec[i] /= norm
    out = []
    for text, label in zip(texts, labels):
        vec = list(base[label])
        for i in range(len(vec)):
            vec[i] += rng.gauss(0, 0.12)
        out.append(vec)
    return out


def embed_qdrant(texts: list[str], project: int, host: str, port: int, collection: str) -> list[list[float]]:
    """从 qdrant 读取已写入的向量（按输入的先后顺序取点）。"""
    url = "http://%s:%s/collections/%s/points/scroll" % (host, port, collection)
    body = json.dumps(
        {"limit": max(len(texts), 1), "with_vector": True, "with_payload": True,
         "filter": {"must": [{"key": "projectId", "match": {"value": project}}]}}
    ).encode("utf-8")
    req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=10) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    points = (data.get("result") or {}).get("points") or []
    vectors = [p.get("vector") for p in points if p.get("vector")]
    if len(vectors) < len(texts):
        raise RuntimeError("qdrant 向量不足：需要 %s 条，实际 %s 条" % (len(texts), len(vectors)))
    return vectors[: len(texts)]


def embed_http(texts: list[str]) -> list[list[float]]:
    base = (os.environ.get("LUMI_EMBED_BASE_URL") or "").rstrip("/")
    model = os.environ.get("LUMI_EMBED_MODEL") or ""
    api_key = os.environ.get("LUMI_EMBED_API_KEY") or ""
    if not base or not model or not api_key:
        raise RuntimeError("缺少环境变量 LUMI_EMBED_BASE_URL / LUMI_EMBED_MODEL / LUMI_EMBED_API_KEY")
    payload = json.dumps({"model": model, "input": texts}).encode("utf-8")
    req = urllib.request.Request(
        base + "/embeddings",
        data=payload,
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + api_key},
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    items = data.get("data") or []
    vectors = [item.get("embedding") for item in items if item.get("embedding")]
    if len(vectors) != len(texts):
        raise RuntimeError("返回向量数不符：期望 %s，实际 %s" % (len(texts), len(vectors)))
    return vectors


# ------------------------------- 聚类 ---------------------------------

def similarity_matrix(vectors: list[list[float]]) -> list[list[float]]:
    n = len(vectors)
    return [[1.0 if i == j else cosine(vectors[i], vectors[j]) for j in range(n)] for i in range(n)]


def relative_threshold(sim: list[list[float]], alpha: float = 0.4) -> float:
    """FR-12 采用：相对阈值 τ = μ + α·σ（组内成对相似度的均值 + α 倍标准差）。

    为什么不是固定值：同一方面下的评论整体相似度很高（实测基线 0.68–0.73），
    绝对余弦值随 embedding 模型与品类漂移，写死会失效。

    为什么不是 Otsu：实测真实 embedding 下类内与类间分布严重重叠
    （类内 0.765–0.788，类间 0.686–0.740），Otsu 找的间隙点偏低导致欠分割
    （亮度 4 类被压成 2 簇，纯度 0.52）。

    α 的稳健窗口实测为 [0.2, 0.6]，取中值 0.4。
    """
    values = [sim[i][j] for i in range(len(sim)) for j in range(i + 1, len(sim))]
    if len(values) < 4:
        return 0.75
    mu = sum(values) / len(values)
    var = sum((value - mu) ** 2 for value in values) / len(values)
    return mu + alpha * (var ** 0.5)


def otsu_threshold(sim: list[list[float]], low: float = 0.50, high: float = 0.92) -> float:
    """（已废弃，保留用于对照）一维 Otsu 二分阈值。

    在合成向量上有效，在真实 embedding 上因分布重叠而欠分割。
    """
    values = sorted(sim[i][j] for i in range(len(sim)) for j in range(i + 1, len(sim)))
    if len(values) < 4:
        return high
    total = sum(values)
    best_val, best_at = -1.0, values[len(values) // 2]
    for k in range(1, len(values)):
        left, right = values[:k], values[k:]
        w_left = len(left) / len(values)
        w_right = 1 - w_left
        m_left = sum(left) / len(left)
        m_right = sum(right) / len(right)
        between = w_left * w_right * (m_left - m_right) ** 2
        if between > best_val:
            best_val, best_at = between, (left[-1] + right[0]) / 2
    return min(high, max(low, best_at))


def average_link_cluster(sim: list[list[float]], tau: float) -> list[list[int]]:
    """平均连接层次聚类：反复合并平均相似度最高且 >= tau 的两个簇。"""
    clusters: list[list[int]] = [[i] for i in range(len(sim))]
    while len(clusters) > 1:
        best_pair, best_val = None, -1.0
        for i in range(len(clusters)):
            for j in range(i + 1, len(clusters)):
                vals = [sim[a][b] for a in clusters[i] for b in clusters[j]]
                avg = sum(vals) / len(vals)
                if avg > best_val:
                    best_pair, best_val = (i, j), avg
        if best_pair is None or best_val < tau:
            break
        i, j = best_pair
        clusters[i] = clusters[i] + clusters[j]
        clusters.pop(j)
    return clusters


def merge_fragments(clusters: list[list[int]], sim: list[list[float]], total: int) -> list[list[int]]:
    """FR-09：单簇占比 <5% 视为碎片，并入与其最相似的簇（保留证据，不丢弃）。

    与 app/attribution.py 保持一致：严格按 5% 判定、不设最小常量，
    并用整数乘法比较避开浮点边界抖动（40*0.05 = 2.0000000000000004）。
    """
    while True:
        small = next((c for c in clusters if len(c) * 20 < total), None)
        if small is None or len(clusters) < 2:
            break
        clusters.remove(small)
        target, best = None, -1.0
        for other in clusters:
            vals = [sim[a][b] for a in small for b in other]
            avg = sum(vals) / len(vals)
            if avg > best:
                target, best = other, avg
        target.extend(small)
    return clusters


def dominant_label(cluster: list[int], labels: list[str]) -> tuple[str, float]:
    """簇内主类与占比。"""
    tally: dict[str, int] = {}
    for idx in cluster:
        tally[labels[idx]] = tally.get(labels[idx], 0) + 1
    name, count = max(tally.items(), key=lambda kv: kv[1])
    return name, count / max(1, len(cluster))


def purity(clusters: list[list[int]], labels: list[str]) -> float:
    correct = 0
    for cluster in clusters:
        tally: dict[str, int] = {}
        for idx in cluster:
            tally[labels[idx]] = tally.get(labels[idx], 0) + 1
        correct += max(tally.values())
    return correct / max(1, len(labels))


# ------------------------------- 主流程 ---------------------------------

def run_for_aspect(name: str, texts: list[str], labels: list[str], args) -> dict:
    # FR-08：先按原文去重，条数按原始条数回显
    seen: dict[str, int] = {}
    uniq_texts: list[str] = []
    uniq_labels: list[str] = []
    for text, label in zip(texts, labels):
        if text in seen:
            continue
        seen[text] = 1
        uniq_texts.append(text)
        uniq_labels.append(label)

    if args.embed == "oracle":
        vectors = embed_oracle(uniq_texts, uniq_labels, args.seed)
    elif args.embed == "qdrant":
        vectors = embed_qdrant(uniq_texts, args.project, args.qdrant_host, args.qdrant_port, args.collection)
    else:
        vectors = embed_http(uniq_texts)

    sim = similarity_matrix(vectors)
    if args.diag:
        same, diff = [], []
        for i in range(len(uniq_texts)):
            for j in range(i + 1, len(uniq_texts)):
                (same if uniq_labels[i] == uniq_labels[j] else diff).append(sim[i][j])
        print("- %s：类内均值 %.3f（%s 对），类间均值 %.3f（%s 对）" % (
            name,
            sum(same) / len(same) if same else 0,
            len(same),
            sum(diff) / len(diff) if diff else 0,
            len(diff),
        ))
    clusters = average_link_cluster(sim, args.tau)
    clusters = merge_fragments(clusters, sim, len(uniq_texts))
    truth_count = len(set(uniq_labels))
    frag = len(clusters) / max(1, truth_count)
    return {
        "方面": name,
        "原始条数": len(texts),
        "去重后": len(uniq_texts),
        "真实类数": truth_count,
        "簇数": len(clusters),
        "碎片度": round(frag, 2),
        "纯度": round(purity(clusters, uniq_labels), 3),
        "可用": frag <= 2.0 and len(clusters) <= 8,
        "详情": [
            {
                "簇大小": len(c),
                "主类": dominant_label(c, uniq_labels)[0] if c else "",
                "主类占比": round(dominant_label(c, uniq_labels)[1], 2) if c else 0.0,
                "样例": uniq_texts[c[0]][:22] if c else "",
            }
            for c in sorted(clusters, key=len, reverse=True)
        ],
    }


def bigram_sim(a: str, b: str) -> float:
    """字面相似度（字符 bigram 余弦），用作向量的对照基线。"""
    def grams(text: str) -> dict[str, int]:
        out: dict[str, int] = {}
        for i in range(len(text) - 1):
            out[text[i : i + 2]] = out.get(text[i : i + 2], 0) + 1
        return out

    ga, gb = grams(a), grams(b)
    if not ga or not gb:
        return 0.0
    dot = sum(v * gb.get(k, 0) for k, v in ga.items())
    na = math.sqrt(sum(v * v for v in ga.values()))
    nb = math.sqrt(sum(v * v for v in gb.values()))
    return dot / (na * nb)


def run_scale(args) -> None:
    """尺度测量：用 qdrant 里的真实向量，对比「向量相似度」与「字面相似度」。

    不需要任何密钥：只读已在运行的 qdrant 与 MySQL（本地开发库）。
    目的有两个：
      1. 测出真实 embedding 的相似度尺度，用于校准聚类阈值；
      2. 找出「字面不相似但向量相似」的样本对——这是语义归并能力的直接证据。
    """
    url = "http://%s:%s/collections/%s/points/scroll" % (args.qdrant_host, args.qdrant_port, args.collection)
    body = json.dumps({"limit": 500, "with_vector": True, "with_payload": True}).encode("utf-8")
    req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=15) as resp:
        points = (json.loads(resp.read().decode("utf-8")).get("result") or {}).get("points") or []
    if not points:
        print("qdrant 无向量，无法测量")
        return
    dump = subprocess.run(
        ["docker", "exec", "lumi-mysql", "mysql", "--default-character-set=utf8mb4",
         "-ulumiinsight", "-plumiinsight", "-D", "lumiinsight",
         "-N", "-B", "-e", "SELECT id, content FROM review"],
        capture_output=True, text=True,
    )
    texts = {}
    for line in (dump.stdout or "").splitlines():
        parts = line.split("\t", 1)
        if len(parts) == 2:
            texts[parts[0].strip()] = parts[1].strip()

    items = []
    for p in points:
        rid = str(p.get("id"))
        if rid in texts and p.get("vector"):
            items.append((texts[rid], p.get("vector"), (p.get("payload") or {}).get("aspects") or []))
    print("可用于对比的评论：%s 条\n" % len(items))

    pairs = []
    for i in range(len(items)):
        for j in range(i + 1, len(items)):
            vec = cosine(items[i][1], items[j][1])
            lit = bigram_sim(items[i][0], items[j][0])
            same = bool(set(items[i][2]) & set(items[j][2]))
            pairs.append((vec, lit, same, items[i][0], items[j][0]))
    if not pairs:
        return

    vecs = [p[0] for p in pairs]
    lits = [p[1] for p in pairs]
    print("| 指标 | 向量相似度 | 字面相似度 |")
    print("|---|---|---|")
    print("| 均值 | %.3f | %.3f |" % (sum(vecs) / len(vecs), sum(lits) / len(lits)))
    print("| 最小 / 最大 | %.3f / %.3f | %.3f / %.3f |" % (min(vecs), max(vecs), min(lits), max(lits)))

    diff = [p[0] - p[1] for p in pairs]
    mean_v = sum(vecs) / len(vecs)
    mean_l = sum(lits) / len(lits)
    corr = sum((v - mean_v) * (l - mean_l) for v, l in zip(vecs, lits)) / max(
        1e-9, math.sqrt(sum((v - mean_v) ** 2 for v in vecs) * sum((l - mean_l) ** 2 for l in lits))
    )
    print("\n向量与字面的相关系数：**%.3f**（越低说明向量抓到的不是字面重合）" % corr)
    print("向量相似度高于字面最多的 5 对（语义归并证据）：\n")
    print("| 向量 | 字面 | 差值 | 评论 A | 评论 B |")
    print("|---|---|---|---|---|")
    for vec, lit, same, a, b in sorted(pairs, key=lambda p: p[0] - p[1], reverse=True)[:5]:
        print("| %.3f | %.3f | +%.3f | %s | %s |" % (vec, lit, vec - lit, a[:18], b[:18]))
    print("\n字面相似但向量不相似的 3 对（字面法会误判的证据）：\n")
    print("| 向量 | 字面 | 差值 | 评论 A | 评论 B |")
    print("|---|---|---|---|---|")
    for vec, lit, same, a, b in sorted(pairs, key=lambda p: p[1] - p[0], reverse=True)[:3]:
        print("| %.3f | %.3f | %.3f | %s | %s |" % (vec, lit, vec - lit, a[:18], b[:18]))
    print("\n> 注：qdrant 中的向量来自演示项目（模板化样例），本测量用于确认通道可用与相似度尺度，")
    print("> 不能替代多样性评测集上的碎片度验收。")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=str(DEFAULT_CSV))
    parser.add_argument("--embed", default="oracle", choices=["oracle", "qdrant", "http"])
    parser.add_argument("--tau", type=float, default=0.80)
    parser.add_argument("--sweep", action="store_true", help="扫描阈值 0.60~0.92")
    parser.add_argument("--aspect", default="", help="只跑指定方面")
    parser.add_argument("--project", type=int, default=2)
    parser.add_argument("--qdrant-host", default="127.0.0.1")
    parser.add_argument("--qdrant-port", type=int, default=6333)
    parser.add_argument("--collection", default="lumi_reviews")
    parser.add_argument("--seed", type=int, default=7)
    parser.add_argument("--diag", action="store_true", help="打印类内与类间相似度分布")
    parser.add_argument("--scale", action="store_true", help="用 qdrant 真实向量测量相似度尺度")
    args = parser.parse_args()

    if args.scale:
        run_scale(args)
        return

    rows = load_rows(Path(args.csv))
    groups: dict[str, tuple[list[str], list[str]]] = {}
    for row in rows:
        label = str(row.get("预期类别") or "").split("-")[0].strip()
        if args.aspect and label != args.aspect:
            continue
        texts, labels = groups.get(label, ([], []))
        texts.append(str(row.get("原文") or ""))
        labels.append(str(row.get("预期类别") or ""))
        groups[label] = (texts, labels)

    if args.sweep:
        print("| 阈值 | 方面 | 簇数 | 真实类数 | 碎片度 | 纯度 | 可用 |")
        print("|---|---|---|---|---|---|---|")
        for tau in [0.60, 0.65, 0.70, 0.75, 0.80, 0.85, 0.90, 0.92]:
            args.tau = tau
            for name, (texts, labels) in sorted(groups.items()):
                r = run_for_aspect(name, texts, labels, args)
                print("| %.2f | %s | %s | %s | %.2f | %.2f | %s |" % (
                    tau, r["方面"], r["簇数"], r["真实类数"], r["碎片度"], r["纯度"], "是" if r["可用"] else "否"))
        return

    print("# 归因聚簇验证（通道：%s，阈值 %.2f）\n" % (args.embed, args.tau))
    for name, (texts, labels) in sorted(groups.items()):
        try:
            r = run_for_aspect(name, texts, labels, args)
        except Exception as exc:
            print("## %s\n\n失败：%s\n" % (name, exc))
            continue
        print("## %s：%s 条 → %s 簇（真实 %s 类），碎片度 %.2f，纯度 %.2f → %s" % (
            r["方面"], r["去重后"], r["簇数"], r["真实类数"], r["碎片度"], r["纯度"],
            "可用" if r["可用"] else "不可用"))
        print("| 簇大小 | 主类 | 样例 |")
        print("|---|---|---|")
        for item in r["详情"][:10]:
            print("| %s | %s | %s |" % (item["簇大小"], item["主类"], item["样例"]))
        print()


if __name__ == "__main__":
    main()
