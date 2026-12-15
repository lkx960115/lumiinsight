#!/usr/bin/env python3
"""归因真实验收：用线上真实 embedding（qdrant）对评测集跑聚类。

与离线探针的区别：
- 探针用合成向量（oracle）验证算法本身；
- 本脚本用**线上真实链路产出的向量**验证方案能否成立。

数据来源（全为只读）：
1. MySQL review 表：project_id=3 的评论原文与 id
2. qdrant lumi_reviews：point id == review id，取真实向量与模型打的方面
3. eval/fixtures/attribution-diversity.csv：人工标注的「预期类别」（ground truth）

不写库、不改业务代码、不触碰 API Key。
"""

from __future__ import annotations

import argparse
import csv
import importlib.util
import json
import subprocess
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROBE = ROOT / "eval/attribution_cluster_probe.py"
CSV_PATH = ROOT / "eval/fixtures/attribution-diversity.csv"


def load_probe():
    spec = importlib.util.spec_from_file_location("probe", PROBE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def mysql_query(sql: str) -> list[str]:
    cmd = [
        "docker", "exec", "lumi-mysql", "mysql", "--default-character-set=utf8mb4",
        "-ulumiinsight", "-plumiinsight", "-D", "lumiinsight", "-N", "-B", "-e", sql,
    ]
    out = subprocess.run(cmd, capture_output=True, text=True)
    lines = [line for line in out.stdout.splitlines() if line.strip()]
    return [line for line in lines if "Warning" not in line]


def load_reviews(project: int) -> dict[int, str]:
    """review id -> 原文"""
    rows = mysql_query("SELECT id, content FROM review WHERE project_id=%s" % project)
    out = {}
    for line in rows:
        rid, _, content = line.partition("\t")
        try:
            out[int(rid)] = content.strip()
        except ValueError:
            continue
    return out


def load_vectors(project: int, host: str, port: int, collection: str) -> tuple[dict[int, list[float]], dict[int, list[str]]]:
    """point id -> (向量, 方面列表)"""
    url = "http://%s:%s/collections/%s/points/scroll" % (host, port, collection)
    vectors: dict[int, list[float]] = {}
    aspects: dict[int, list[str]] = {}
    offset = None
    while True:
        body: dict = {
            "limit": 200,
            "with_vector": True,
            "with_payload": True,
            "filter": {"must": [{"key": "projectId", "match": {"value": project}}]},
        }
        if offset is not None:
            body["offset"] = offset
        req = urllib.request.Request(
            url, data=json.dumps(body).encode("utf-8"), headers={"Content-Type": "application/json"}
        )
        with urllib.request.urlopen(req, timeout=20) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        result = data.get("result") or {}
        points = result.get("points") or []
        for point in points:
            pid = point.get("id")
            vec = point.get("vector")
            if pid is None or not vec:
                continue
            vectors[int(pid)] = [float(v) for v in vec]
            payload = point.get("payload") or {}
            aspects[int(pid)] = list(payload.get("aspects") or [])
        offset = result.get("next_page_offset")
        if not offset or not points:
            break
    return vectors, aspects


def dominant_label(cluster: list[int], labels: list[str]) -> tuple[str, float]:
    """簇内主类与占比（修正探针中的变量遮蔽写法）。"""
    tally: dict[str, int] = {}
    for idx in cluster:
        tally[labels[idx]] = tally.get(labels[idx], 0) + 1
    name, count = max(tally.items(), key=lambda kv: kv[1])
    return name, count / max(1, len(cluster))


def cluster_group(probe, name: str, texts: list[str], labels: list[str],
                  vectors: list[list[float]], tau_mode: str, fixed_tau: float,
                  alpha: float = 0.4) -> dict:
    sim = probe.similarity_matrix(vectors)

    same, diff = [], []
    for i in range(len(texts)):
        for j in range(i + 1, len(texts)):
            (same if labels[i] == labels[j] else diff).append(sim[i][j])
    same_avg = sum(same) / len(same) if same else 0.0
    diff_avg = sum(diff) / len(diff) if diff else 0.0

    if tau_mode == "relative":
        tau = probe.relative_threshold(sim, alpha)
    elif tau_mode == "otsu":
        tau = probe.otsu_threshold(sim)
    else:
        tau = fixed_tau
    clusters = probe.average_link_cluster(sim, tau)
    raw_clusters = [list(c) for c in clusters]
    clusters = probe.merge_fragments(clusters, sim, len(texts))

    truth_count = len(set(labels))
    frag = len(clusters) / max(1, truth_count)
    pur = probe.purity(clusters, labels)

    details = []
    for cluster in sorted(clusters, key=len, reverse=True):
        top, ratio = dominant_label(cluster, labels)
        details.append({
            "簇大小": len(cluster),
            "主类": top,
            "主类占比": round(ratio, 2),
            "样例": [texts[i][:20] for i in cluster[:2]],
        })
    return {
        "方面": name,
        "条数": len(texts),
        "真实类数": truth_count,
        "类内相似度": round(same_avg, 3),
        "类间相似度": round(diff_avg, 3),
        "间隙": round(same_avg - diff_avg, 3),
        "阈值": round(tau, 3),
        "合并前簇数": len(raw_clusters),
        "簇数": len(clusters),
        "碎片度": round(frag, 2),
        "纯度": round(pur, 3),
        "可用": frag <= 2.0 and len(clusters) <= 8,
        "详情": details,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="归因真实验收（线上真实 embedding）")
    parser.add_argument("--project", type=int, default=3, help="评测项目 id（默认 3）")
    parser.add_argument("--group", choices=["truth", "model", "both"], default="both",
                        help="truth=按人工标注分组（验证算法）；model=按模型打的方面分组（模拟线上）")
    parser.add_argument("--tau-mode", choices=["relative", "otsu", "fixed"], default="relative",
                        help="relative=μ+ασ（推荐）；otsu=对照；fixed=固定值")
    parser.add_argument("--alpha", type=float, default=0.4, help="相对阈值的 α 系数")
    parser.add_argument("--tau", type=float, default=0.75)
    parser.add_argument("--qdrant-host", default="127.0.0.1")
    parser.add_argument("--qdrant-port", type=int, default=6333)
    parser.add_argument("--collection", default="lumi_reviews")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    probe = load_probe()

    reviews = load_reviews(args.project)
    vectors, aspects = load_vectors(args.project, args.qdrant_host, args.qdrant_port, args.collection)

    truth: dict[str, str] = {}
    with open(CSV_PATH, encoding="utf-8-sig") as handle:
        for row in csv.DictReader(handle):
            truth[row["原文"].strip()] = row["预期类别"].strip()

    if not reviews:
        raise SystemExit("项目 %s 没有评论，先导入评测集并跑完流水线" % args.project)
    if not vectors:
        raise SystemExit("项目 %s 没有向量，先跑完流水线（INDEXING 完成）" % args.project)

    matched = [rid for rid in reviews if rid in vectors and reviews[rid] in truth]
    print("评论 %s 条 | 有向量 %s 条 | 可比对（有标注+有向量）%s 条" % (
        len(reviews), len(vectors), len(matched)))
    if not matched:
        raise SystemExit("无法匹配，检查 CSV 原文与库内 content 是否一致")

    dim = len(vectors[matched[0]])
    print("向量维度: %s" % dim)
    print()

    results = []

    def run(groups: dict[str, list[int]], tag: str) -> None:
        print("### 分组方式：%s\n" % tag)
        print("| 方面 | 条数 | 真实类数 | 类内 | 类间 | 间隙 | 阈值 | 簇数 | 碎片度 | 纯度 | 结论 |")
        print("|---|---|---|---|---|---|---|---|---|---|---|")
        for name, ids in sorted(groups.items()):
            if len(ids) < 3:
                continue
            texts = [reviews[i] for i in ids]
            labels = [truth[reviews[i]] for i in ids]
            vecs = [vectors[i] for i in ids]
            res = cluster_group(probe, name, texts, labels, vecs, args.tau_mode, args.tau, args.alpha)
            results.append({"分组方式": tag, **res})
            print("| %s | %s | %s | %.3f | %.3f | %.3f | %.3f | %s | %.2f | %.3f | %s |" % (
                res["方面"], res["条数"], res["真实类数"], res["类内相似度"], res["类间相似度"],
                res["间隙"], res["阈值"], res["簇数"], res["碎片度"], res["纯度"],
                "可用" if res["可用"] else "不可用"))
        print()
        for res in [r for r in results if r["分组方式"] == tag]:
            print("**%s**（%s 条 → %s 簇）" % (res["方面"], res["条数"], res["簇数"]))
            for detail in res["详情"]:
                print("- %s 条 · 主类「%s」%.0f%% · %s" % (
                    detail["簇大小"], detail["主类"], detail["主类占比"] * 100, "／".join(detail["样例"])))
            print()

    if args.group in ("truth", "both"):
        groups: dict[str, list[int]] = {}
        for rid in matched:
            aspect = truth[reviews[rid]].split("-")[0]
            groups.setdefault(aspect, []).append(rid)
        run(groups, "人工标注方面")

    if args.group in ("model", "both"):
        groups: dict[str, list[int]] = {}
        for rid in matched:
            for aspect in aspects.get(rid) or ["(无方面)"]:
                groups.setdefault(aspect, []).append(rid)
        groups = {k: v for k, v in groups.items() if len(v) >= 3}
        run(groups, "模型打的方面")

    usable = [r for r in results if r["可用"]]
    print("== 汇总 ==")
    print("可用组 %s / %s" % (len(usable), len(results)))
    if usable:
        print("平均碎片度 %.2f | 平均纯度 %.3f" % (
            sum(r["碎片度"] for r in usable) / len(usable),
            sum(r["纯度"] for r in usable) / len(usable)))

    if args.json:
        print(json.dumps(results, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
