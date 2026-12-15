import math
import unittest
from unittest import mock

import app.attribution as attribution
from app.attribution import (
    MIN_UNIQUE,
    attribute_aspects,
    average_link_cluster,
    cosine,
    merge_fragments,
    relative_threshold,
    similarity_matrix,
)


def synth(groups, seed=7, noise=0.18):
    """合成向量：组内相似、组间不相似（仅用于测试算法，不用于验证真实效果）。"""
    import random

    rng = random.Random(seed)
    dim = 16
    bases = []
    for _ in groups:
        bases.append([rng.gauss(0, 1) for _ in range(dim)])
    vectors, labels, texts = [], [], []
    for index, (name, count) in enumerate(groups):
        base = bases[index]
        for i in range(count):
            vec = [value + rng.gauss(0, noise) for value in base]
            norm = math.sqrt(sum(v * v for v in vec)) or 1
            vectors.append([v / norm for v in vec])
            labels.append(name)
            texts.append("%s 的表述 %d" % (name, i + 1))
    return vectors, labels, texts


def build_item(aspect, texts, vectors, start_id=1):
    return {
        "aspect": aspect,
        "reviews": [{"id": start_id + i, "content": t} for i, t in enumerate(texts)],
        "vectors": vectors,
    }


class ClusterAlgorithmTest(unittest.TestCase):
    def test_cosine_basic(self):
        self.assertAlmostEqual(1.0, cosine([1.0, 2.0], [1.0, 2.0]), places=6)
        self.assertAlmostEqual(0.0, cosine([1.0, 0.0], [0.0, 1.0]), places=6)
        self.assertEqual(0.0, cosine([0.0, 0.0], [1.0, 1.0]))

    def test_relative_threshold_uses_mu_plus_alpha_sigma(self):
        pairs = {(0, 1): 0.90, (0, 2): 0.10, (0, 3): 0.30, (1, 2): 0.20, (1, 3): 0.40, (2, 3): 0.80}
        sim = [[1.0] * 4 for _ in range(4)]
        for (i, j), value in pairs.items():
            sim[i][j] = value
            sim[j][i] = value
        values = list(pairs.values())
        mu = sum(values) / len(values)
        var = sum((v - mu) ** 2 for v in values) / len(values)
        self.assertAlmostEqual(mu + 0.4 * math.sqrt(var), relative_threshold(sim, 0.4), places=6)

    def test_average_link_recovers_true_groups(self):
        vectors, labels, texts = synth([("暗", 6), ("刺眼", 6), ("光衰", 6)])
        sim = similarity_matrix(vectors)
        clusters = average_link_cluster(sim, relative_threshold(sim, 0.4))
        self.assertEqual(3, len(clusters), "合成数据应还原出 3 簇")

    def test_merge_fragments_absorbs_singleton(self):
        # total=40 时 1 条占 2.5% <5%，孤立单点应被并入最相似的簇，而不是留成碎片
        sim = [[1.0 if i == j else 0.4 for j in range(5)] for i in range(5)]
        sim[0][1] = sim[1][0] = 0.9
        sim[2][3] = sim[3][2] = 0.9
        sim[4][0] = sim[0][4] = 0.8          # 单点与第 1 簇最相似
        clusters = merge_fragments([[0, 1], [2, 3], [4]], sim, 40)
        self.assertEqual(2, len(clusters))
        self.assertIn(4, clusters[0], "单点应并入与其最相似的簇")

    def test_merge_fragments_keeps_small_but_valid_cluster(self):
        """total=10 时 1 条占 10%，按 5% 定义不算碎片，不应被合并。"""
        sim = [[1.0 if i == j else 0.5 for j in range(3)] for i in range(3)]
        clusters = merge_fragments([[0], [1], [2]], sim, 10)
        self.assertEqual(3, len(clusters), "floor 不应有最小常量，否则小样本会被过度合并")

    def test_alpha_window_is_stable(self):
        """α∈[0.2,0.6] 应得到一致的簇数（第四轮实测的稳健区间）。"""
        vectors, _, _ = synth([("暗", 8), ("刺眼", 8), ("光衰", 8), ("不均", 8)])
        sim = similarity_matrix(vectors)
        counts = {len(average_link_cluster(sim, relative_threshold(sim, a))) for a in (0.2, 0.4, 0.6)}
        self.assertEqual(1, len(counts), "α 稳健区间内簇数应一致，实际 %s" % counts)


class AttributeAspectsTest(unittest.TestCase):
    def test_no_vectors_is_unavailable(self):
        """RK-07：无向量时直接不可用，禁止退化为字面聚类。"""
        item = {"aspect": "亮度", "reviews": [{"id": 1, "content": "太暗了"} for _ in range(12)], "vectors": []}
        result = attribute_aspects([item], None)
        row = result["items"][0]
        self.assertTrue(row["unavailable"])
        self.assertEqual([], row["clusters"])
        self.assertEqual("unavailable", result["source"])

    def test_vector_count_mismatch_is_unavailable(self):
        item = build_item("亮度", ["表述 %d" % i for i in range(12)], [[1.0, 0.0]] * 5)
        row = attribute_aspects([item], None)["items"][0]
        self.assertTrue(row["unavailable"])
        self.assertIn("不一致", row["reason"])

    def test_dedup_below_min_unique_is_unavailable(self):
        """FR-07：总量够大但独特表述过少（模板刷评）不产出空聚类。"""
        vectors, _, _ = synth([("暗", 12)])
        texts = ["同一句太暗了"] * 12
        item = build_item("亮度", texts, vectors)
        row = attribute_aspects([item], None)["items"][0]
        self.assertTrue(row["unavailable"])
        self.assertTrue(
            "表述单一" in row["reason"] or "独特表述不足" in row["reason"],
            row["reason"],
        )

    def test_template_spam_with_few_unique_is_unavailable(self):
        """FR-07：总量 ≥10 且独特表述不足 10（少量模板句刷评）。"""
        vectors, _, _ = synth([("暗", 12)])
        texts = (["太暗了挡不住"] * 7) + (["夜里刺眼睡不着"] * 5)
        item = build_item("亮度", texts, vectors)
        row = attribute_aspects([item], None)["items"][0]
        self.assertTrue(row["unavailable"])
        self.assertIn("表述单一", row["reason"])

    def test_small_diverse_sample_still_clusters(self):
        """小样本但有若干独特表述时仍聚类（demo 月度洞察不能整月 unavailable）。"""
        vectors, _, texts = synth([("暗", 2), ("刺眼", 2)])
        item = build_item("亮度", texts, vectors)
        row = attribute_aspects([item], None)["items"][0]
        self.assertFalse(row.get("unavailable"), row.get("reason"))
        self.assertTrue(row["clusters"])

    def test_dedup_keeps_original_count(self):
        """FR-08：去重后聚类，但条数按原始条数回显。"""
        vectors, _, _ = synth([("暗", MIN_UNIQUE), ("刺眼", MIN_UNIQUE)])
        texts = ["暗的表述 %d" % i for i in range(MIN_UNIQUE)]
        texts += ["刺眼的表述 %d" % i for i in range(MIN_UNIQUE)]
        dup_texts = texts + texts[:5]          # 额外 5 条重复
        dup_vectors = vectors + vectors[:5]
        item = build_item("亮度", dup_texts, dup_vectors)
        row = attribute_aspects([item], None)["items"][0]
        self.assertFalse(row.get("unavailable"))
        self.assertEqual(len(dup_texts), row["total"])
        self.assertEqual(len(texts), row["unique"])
        self.assertEqual(len(dup_texts), sum(c["count"] for c in row["clusters"]))

    def test_rule_fallback_names_clusters(self):
        """无模型时降级的是「命名」，不是聚类本身。"""
        vectors, _, texts = synth([("暗", 8), ("刺眼", 8), ("光衰", 8)])
        item = build_item("亮度", texts, vectors)
        result = attribute_aspects([item], None)
        row = result["items"][0]
        self.assertFalse(row.get("unavailable"))
        self.assertTrue(row["clusters"])
        self.assertEqual("rule", result["source"])
        for cluster in row["clusters"]:
            self.assertTrue(cluster["name"])
            self.assertTrue(cluster["evidenceIds"])

    def test_clustering_is_scoped_within_aspect(self):
        """FR-11：每个方面独立聚类，互不干扰。"""
        vectors_a, _, texts_a = synth([("暗", 8), ("刺眼", 8)])
        vectors_b, _, texts_b = synth([("孔位", 8), ("缺件", 8)])
        items = [
            build_item("亮度", texts_a, vectors_a, start_id=1),
            build_item("安装", texts_b, vectors_b, start_id=101),
        ]
        rows = attribute_aspects(items, None)["items"]
        self.assertEqual(2, len(rows))
        ids_a = {i for c in rows[0]["clusters"] for i in c["evidenceIds"]}
        ids_b = {i for c in rows[1]["clusters"] for i in c["evidenceIds"]}
        self.assertFalse(ids_a & ids_b, "不同方面的证据 ID 不应混在一起")

    def test_empty_items_returns_empty(self):
        self.assertEqual("empty", attribute_aspects([], None)["source"])
        self.assertEqual("empty", attribute_aspects([{"aspect": ""}], None)["source"])


class LlmNamingTest(unittest.TestCase):
    """LLM 命名路径用 mock 验证，不真实调用模型。"""

    SPEC = {"baseUrl": "http://x", "model": "m", "apiKey": "k"}

    def _item(self):
        vectors, _, texts = synth([("暗", 8), ("刺眼", 8), ("光衰", 8)])
        return build_item("亮度", texts, vectors)

    def test_llm_names_are_applied(self):
        calls = []

        def fake_chat(spec, prompt):
            calls.append(prompt)
            return ({"clusters": [
                {"groupId": "g1", "name": "空间整体偏暗", "summary": "客厅与餐桌区域照度不足。",
                 "evidenceIds": [1, 2]},
                {"groupId": "g2", "name": "直视刺眼", "summary": "灯面亮度偏高，抬头不适。",
                 "evidenceIds": [9]},
                {"groupId": "g3", "name": "光衰变暗", "summary": "使用数月后灯珠衰减。",
                 "evidenceIds": [17]},
            ]}, {"promptTokens": 100, "completionTokens": 20, "totalTokens": 120})

        with mock.patch.object(attribution, "chat_json", fake_chat):
            result = attribute_aspects([self._item()], self.SPEC)
        self.assertEqual("llm", result["source"])
        names = [c["name"] for c in result["items"][0]["clusters"]]
        self.assertEqual(["空间整体偏暗", "直视刺眼", "光衰变暗"], names)
        self.assertEqual(1, len(calls), "一个方面应只调用一次模型，而不是每簇一次")
        self.assertEqual(120, result["usage"]["totalTokens"])

    def test_evidence_ids_are_filtered_to_cluster(self):
        """证据 ID 必须落在该簇内，防止引用别簇/别项目的原评。"""
        def fake_chat(spec, prompt):
            return ({"clusters": [
                {"groupId": "g1", "name": "空间偏暗", "summary": "照度不足。", "evidenceIds": [999, 1]},
            ]}, {"totalTokens": 10})

        with mock.patch.object(attribution, "chat_json", fake_chat):
            result = attribute_aspects([self._item()], self.SPEC)
        allowed = {1, 2, 3, 4, 5, 6, 7, 8}
        ids = result["items"][0]["clusters"][0]["evidenceIds"]
        self.assertTrue(set(ids) <= allowed, "越界证据 ID 应被过滤，实际 %s" % ids)
        self.assertNotIn(999, ids)

    def test_duplicate_or_aspect_equal_name_falls_back(self):
        """类别名不得重复、不得与方面名相同，否则降级为规则命名。"""
        def fake_chat(spec, prompt):
            return ({"clusters": [
                {"groupId": "g1", "name": "亮度", "summary": "与方面同名。", "evidenceIds": [1]},
                {"groupId": "g2", "name": "空间偏暗", "summary": "照度不足。", "evidenceIds": [9]},
                {"groupId": "g3", "name": "空间偏暗", "summary": "重名。", "evidenceIds": [17]},
            ]}, {"totalTokens": 10})

        with mock.patch.object(attribution, "chat_json", fake_chat):
            result = attribute_aspects([self._item()], self.SPEC)
        clusters = result["items"][0]["clusters"]
        self.assertEqual("rule", clusters[0]["source"], "与方面同名应降级")
        self.assertEqual("rule", clusters[2]["source"], "重名应降级")
        self.assertEqual("llm", clusters[1]["source"])

    def test_model_failure_falls_back_to_rule(self):
        def boom(spec, prompt):
            raise RuntimeError("模型接口 HTTP 500")

        with mock.patch.object(attribution, "chat_json", boom):
            result = attribute_aspects([self._item()], self.SPEC)
        self.assertEqual("rule", result["source"])
        self.assertTrue(result["items"][0]["clusters"])


if __name__ == "__main__":
    unittest.main()
