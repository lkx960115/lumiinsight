"""负向聚合归因：把某方面的 N 条负向评论归纳成几类问题。

设计约束（来自 eval/归因真实验收-第四轮）：
- FR-11：聚类必须在方面内执行。入参按方面分组，结构上杜绝跨方面聚类。
- FR-12：阈值 τ = μ + 0.4σ（组内成对相似度均值 + α 倍标准差）。
       实测真实 embedding 存在「基线抬升」，Otsu 与固定阈值均失效。
- FR-07：总量 ≥10 且去重后独特表述 <10 不做归因（防模板刷评空聚类）；小样本有 ≥2 条独特表述仍聚类。
- FR-08：聚类用去重后的表述，条数按原始条数回显。
- FR-09：单簇占比 <5% 视为碎片并合并；簇数 >8 或碎片度 >3 判定不可用。
- RK-07：无向量时直接不可用，**禁止**退化为字面聚类（碎片比不做更有害）。

无第三方依赖：环境无 numpy，全部用标准库实现。
"""

from __future__ import annotations

import math
from typing import Any

from app.llm import chat_json

MIN_UNIQUE = 10          # FR-07：独特表述下限
FRAGMENT_RATIO = 0.05    # FR-09：单簇占比下限
FRAGMENT_RATIO_INV = 20  # 1 / 0.05，用整数比较避开浮点边界抖动（40*0.05=2.0000000000000004）
MAX_CLUSTERS = 8         # FR-09：簇数上限
MAX_FRAGMENT = 3.0       # FR-09：碎片度上限
DEFAULT_ALPHA = 0.4      # FR-12：相对阈值系数，实测稳健区间 [0.2, 0.6]

ATTRIBUTE_RULES = """你是产品洞察口碑顾问。下面是「{aspect}」方面的负向评论，已按语义相似度分成 {count} 组。
规则：
1. 为每组起一个**中文类别名**，4-8 个字，写清是什么问题（如"调光档位偏暗""客服响应慢"），不要写"质量问题""服务不好"这类空话。
2. 为每组写一句 summary，说明这类问题具体是什么、可能触发条件（安装/批次/季节/使用时长等），只基于原评，不许编造未出现的事实。
3. evidenceIds 只能用该组给出的 id，最多 3 个。
4. 不同组的类别名不得重复，也不得与方面名「{aspect}」相同。
5. 只输出 JSON 对象：{{"clusters":[{{"groupId":"g1","name":"中文类别名","summary":"中文一句","evidenceIds":[id,...]}}]}}，不要 Markdown。
"""


def attribute_aspects(items: list[Any], spec: dict[str, Any] | None,
                      options: dict[str, Any] | None = None) -> dict[str, Any]:
    """对若干方面的负向评论做归因。

    items: [{"aspect": "亮度", "reviews": [{"id":1,"content":"..."}], "vectors": [[...]]}]
    """
    opts = options if isinstance(options, dict) else {}
    alpha = _float(opts.get("alpha"), DEFAULT_ALPHA, 0.0, 2.0)
    usage: dict[str, int] = {}
    out: list[dict[str, Any]] = []

    for row in items:
        if not isinstance(row, dict):
            continue
        aspect = str(row.get("aspect") or "").strip()
        if not aspect:
            continue
        reviews = [r for r in (row.get("reviews") or []) if isinstance(r, dict)]
        vectors = row.get("vectors") if isinstance(row.get("vectors"), list) else []
        result = _attribute_one(aspect, reviews, vectors, alpha)
        if result.get("unavailable"):
            out.append(_pack_unavailable(aspect, result["reason"], len(reviews)))
            continue
        clusters = result["clusters"]
        if spec and spec.get("apiKey"):
            try:
                named, spent = _name_clusters(aspect, clusters, spec)
                usage = _add_usage(usage, spent)
                clusters = named
            except Exception:
                clusters = [_rule_name(c) for c in clusters]
        else:
            clusters = [_rule_name(c) for c in clusters]
        out.append({
            "aspect": aspect,
            "total": result["total"],
            "unique": result["unique"],
            "threshold": result["threshold"],
            "clusters": clusters,
        })

    if not out:
        source = "empty"
    elif all(item.get("unavailable") for item in out):
        source = "unavailable"
    elif any(cluster.get("source") == "llm"
             for item in out for cluster in (item.get("clusters") or [])):
        source = "llm"
    else:
        source = "rule"
    return {"items": out, "source": source, "usage": usage}


# --------------------------- 单个方面的归因 ---------------------------

def _attribute_one(aspect: str, reviews: list[dict[str, Any]],
                   vectors: list[Any], alpha: float) -> dict[str, Any]:
    pairs = _zip_reviews_vectors(reviews, vectors)
    if len(pairs) < 2:
        return {"unavailable": True, "reason": "评论不足 2 条"}
    if len(pairs) != len(reviews):
        return {"unavailable": True, "reason": "向量条数与评论不一致"}
    if len(pairs[0][1]) == 0:
        return {"unavailable": True, "reason": "向量为空"}

    # FR-08：聚类用去重后的表述，条数按原始条数回显
    uniq: list[tuple[int, str, list[float]]] = []
    seen: set[str] = set()
    counts: dict[str, int] = {}
    for rid, content, vector in pairs:
        counts[content] = counts.get(content, 0) + 1
        if content in seen:
            continue
        seen.add(content)
        uniq.append((rid, content, vector))

    # FR-07：防模板刷评——总量够大但独特表述过少才拦截；小样本有 ≥2 条独特表述仍做聚类
    if len(uniq) < 2:
        return {"unavailable": True, "reason": "独特表述不足 2 条，本期不做归因"}
    if len(pairs) >= MIN_UNIQUE and len(uniq) < MIN_UNIQUE:
        return {"unavailable": True, "reason": "表述单一（%s 条里独特表述仅 %s，需 ≥%s），本期不做归因"
                % (len(pairs), len(uniq), MIN_UNIQUE)}

    matrix = similarity_matrix([item[2] for item in uniq])
    threshold = relative_threshold(matrix, alpha)
    clusters = average_link_cluster(matrix, threshold)
    clusters = merge_fragments(clusters, matrix, len(uniq))

    # FR-09：碎片度过高或簇数过多，判定不可用
    if len(clusters) > MAX_CLUSTERS:
        return {"unavailable": True, "reason": "簇数 %s 超过上限 %s，归因不可用" % (len(clusters), MAX_CLUSTERS)}

    built = []
    for group_id, cluster in enumerate(sorted(clusters, key=len, reverse=True), start=1):
        members = [uniq[i] for i in cluster]
        # 回显原始条数：去重丢弃的重复表述要算回影响面
        total = sum(counts.get(content, 1) for _, content, _ in members)
        built.append({
            "groupId": "g%d" % group_id,
            "count": total,
            "unique": len(members),
            "evidenceIds": [rid for rid, _, _ in members],
            "samples": [content for _, content, _ in members[:6]],
        })
    return {
        "unavailable": False,
        "total": len(pairs),
        "unique": len(uniq),
        "threshold": round(threshold, 3),
        "clusters": built,
    }


def _zip_reviews_vectors(reviews: list[dict[str, Any]], vectors: list[Any]) -> list[tuple[int, str, list[float]]]:
    pairs: list[tuple[int, str, list[float]]] = []
    for index, row in enumerate(reviews):
        rid = row.get("id")
        content = str(row.get("content") or "").strip()
        if rid is None or not content:
            continue
        if index >= len(vectors) or not isinstance(vectors[index], list):
            continue
        try:
            vector = [float(value) for value in vectors[index]]
        except (TypeError, ValueError):
            continue
        if not vector:
            continue
        pairs.append((int(rid), content[:800], vector))
    return pairs


# ------------------------------ 聚类算法 ------------------------------

def cosine(a: list[float], b: list[float]) -> float:
    dot = 0.0
    na = 0.0
    nb = 0.0
    for x, y in zip(a, b):
        dot += x * y
        na += x * x
        nb += y * y
    if na <= 0 or nb <= 0:
        return 0.0
    return dot / math.sqrt(na * nb)


def similarity_matrix(vectors: list[list[float]]) -> list[list[float]]:
    n = len(vectors)
    return [[1.0 if i == j else cosine(vectors[i], vectors[j]) for j in range(n)] for i in range(n)]


def relative_threshold(sim: list[list[float]], alpha: float = DEFAULT_ALPHA) -> float:
    """FR-12：τ = μ + α·σ。

    为什么不是固定值：同一方面下评论整体相似度很高（实测基线 0.65–0.72），
    绝对余弦值随 embedding 模型与品类漂移。

    为什么不是 Otsu：真实 embedding 下类内（0.766–0.788）与类间（0.654–0.720）
    分布重叠，Otsu 取的间隙点偏低导致欠分割（实测纯度 0.739 vs 相对阈值 0.943）。
    """
    values = [sim[i][j] for i in range(len(sim)) for j in range(i + 1, len(sim))]
    if len(values) < 2:
        return 1.0
    mu = sum(values) / len(values)
    var = sum((value - mu) ** 2 for value in values) / len(values)
    return mu + alpha * math.sqrt(var)


def average_link_cluster(sim: list[list[float]], tau: float) -> list[list[int]]:
    """平均连接层次聚类：反复合并平均相似度最高且 ≥ τ 的两个簇。"""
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

    floor 严格按 5% 判定，不设最小常量：否则小样本下（如 total=10，1 条占 10%
    本不算碎片）会被错误合并。用整数乘法比较，避免浮点边界抖动。
    """
    while True:
        small = next((c for c in clusters if len(c) * FRAGMENT_RATIO_INV < total), None)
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


# ------------------------------ LLM 命名 ------------------------------

def _name_clusters(aspect: str, clusters: list[dict[str, Any]],
                   spec: dict[str, Any]) -> tuple[list[dict[str, Any]], dict[str, int]]:
    """一个方面的所有簇合并成一次调用：命名一致性更好，且调用次数 = 方面数而非簇数。"""
    prompt = ATTRIBUTE_RULES.format(aspect=aspect, count=len(clusters))
    for cluster in clusters:
        lines = "\n".join("[%s] %s" % (rid, text)
                          for rid, text in zip(cluster["evidenceIds"], cluster["samples"]))
        prompt += "\n\n组 %s（%s 条）：\n%s" % (cluster["groupId"], cluster["count"], lines)
    data, usage = chat_json(spec, prompt)
    raw = data.get("clusters") if isinstance(data, dict) else None
    by_id: dict[str, dict[str, Any]] = {}
    if isinstance(raw, list):
        for item in raw:
            if isinstance(item, dict) and item.get("groupId"):
                by_id[str(item["groupId"])] = item
    used: set[str] = set()
    out = []
    for cluster in clusters:
        row = by_id.get(cluster["groupId"]) or {}
        name = str(row.get("name") or "").strip()
        summary = str(row.get("summary") or "").strip()
        ids = _filter_ids(row.get("evidenceIds"), cluster["evidenceIds"])
        if not ids:
            ids = cluster["evidenceIds"][:3]
        if not name or name == aspect or name in used:
            fallback = _rule_name(cluster)
            out.append(fallback)
            used.add(fallback["name"])
            continue
        used.add(name)
        out.append({
            "groupId": cluster["groupId"],
            "name": name,
            "summary": summary or ("原评集中反映「%s」。" % cluster["samples"][0][:20]),
            "count": cluster["count"],
            "evidenceIds": ids[:3],
            "source": "llm",
        })
    return out, usage


def _rule_name(cluster: dict[str, Any]) -> dict[str, Any]:
    """无模型时的降级：簇本身是向量聚出来的，只是名字改用原评摘录（不是字面聚类降级）。"""
    sample = cluster["samples"][0] if cluster["samples"] else ""
    head = sample[:16] + ("…" if len(sample) > 16 else "")
    return {
        "groupId": cluster["groupId"],
        "name": "「%s」类" % head,
        "summary": "同类表述 %s 条，代表原评：%s" % (cluster["count"], sample[:40]),
        "count": cluster["count"],
        "evidenceIds": cluster["evidenceIds"][:3],
        "source": "rule",
    }


def _pack_unavailable(aspect: str, reason: str, total: int) -> dict[str, Any]:
    return {"aspect": aspect, "total": total, "clusters": [], "unavailable": True, "reason": reason}


# ------------------------------- 工具 -------------------------------

def _filter_ids(raw: Any, allowed: list[int]) -> list[int]:
    ids: list[int] = []
    if not isinstance(raw, list):
        return ids
    for item in raw:
        try:
            value = int(item)
        except (TypeError, ValueError):
            continue
        if value in allowed and value not in ids:
            ids.append(value)
    return ids


def _float(value: Any, default: float, low: float, high: float) -> float:
    try:
        out = float(value)
    except (TypeError, ValueError):
        return default
    return min(high, max(low, out))


def _add_usage(left: dict[str, int], right: dict[str, int]) -> dict[str, int]:
    for key in ("promptTokens", "completionTokens", "totalTokens"):
        left[key] = int(left.get(key) or 0) + int(right.get(key) or 0)
    return left
