"""Recheck the local pgvector benchmark from row IDs, timings and actual execution plans."""
import argparse
import json
import math
from pathlib import Path
from urllib.request import urlopen

PROFILES = ("exact", "hnsw40", "hnsw160", "hnswIterative", "btree")
SETTINGS = dict(zip(PROFILES, [(None, False), (40, False), (160, False), (40, True), (None, False)]))


def leaves(plan):
    yield plan
    for child in plan.get("Plans", []):
        yield from leaves(child)


def archive_batch(row_id):
    bucket = row_id % 100
    return "audit" if bucket == 0 else "quarterly" if bucket <= 25 else "current"


def verify(report):
    assert report["model"] == "qwen3-embedding:0.6b"
    assert report["dimensions"] == 1024
    assert report["topK"] == 10
    assert report["repeats"] == 9
    assert report["warmups"] == 2
    assert report["seed"] == 20261128
    assert report["copies"] == 1024
    assert len(report["sources"]) == 7
    assert {item["format"] for item in report["sources"]} == {"PDF", "Markdown", "HTML"}
    assert all(item["url"].startswith("/") and "#" in item["url"] for item in report["sources"])
    size = report["copies"] * len(report["sources"])
    scopes = {item["id"]: item["eligible"] for item in report["scopes"]}
    assert scopes == {
        "all": size,
        **{scope: sum(archive_batch(row_id) == scope for row_id in range(1, size + 1))
           for scope in ("quarterly", "audit")},
    }
    assert all(index["bytes"] > 0 and index["buildMs"] > 0 for index in report["indexes"])
    assert [item["name"] for item in report["indexes"]] == ["index_lab_hnsw", "index_lab_batch"]

    rows = {(item["scope"], item["profile"]): item for item in report["measurements"]}
    assert len(report["measurements"]) == len(rows) == 14
    assert set(rows) == {(scope, profile) for scope in scopes for profile in PROFILES
                         if scope != "all" or profile != "btree"}
    questions = [item["query"] for item in rows[("all", "exact")]["questions"]]
    assert len(questions) == len(set(questions)) == 6
    for (scope, profile), row in rows.items():
        assert (row["ef"], row["iterative"]) == SETTINGS[profile]
        assert [item["query"] for item in row["questions"]] == questions
        baseline = rows[(scope, "exact")]["questions"]
        nodes = list(leaves(row["plan"]["Plan"]))
        plan_indexes = {node.get("Index Name") for node in nodes} - {None}
        if profile == "exact":
            assert not plan_indexes and any(node["Node Type"] == "Seq Scan" for node in nodes)
        else:
            assert plan_indexes == ({"index_lab_batch"} if profile == "btree" else {"index_lab_hnsw"})
        if scope != "all" and profile.startswith("hnsw"):
            assert any("archive_batch" in node.get("Filter", "") for node in nodes)
        elif profile == "btree":
            assert any("archive_batch" in node.get("Index Cond", "") for node in nodes)
        assert row["plan"]["Plan"]["Actual Rows"] == len(row["questions"][0]["hits"])

        samples = []
        overlap = 0
        short = 0
        for actual, exact in zip(row["questions"], baseline):
            ids = {hit["id"] for hit in actual["hits"]}
            truth = {hit["id"] for hit in exact["hits"]}
            distances = [hit["distance"] for hit in actual["hits"]]
            assert len(truth) == 10
            assert len(actual["hits"]) == len(ids) <= 10
            assert all(1 <= row_id <= size for row_id in ids)
            assert scope == "all" or all(archive_batch(row_id) == scope for row_id in ids)
            assert distances == sorted(distances) and all(math.isfinite(d) for d in distances)
            assert actual["matches"] == len(ids & truth)
            if profile in ("exact", "btree"):
                assert actual["hits"] == exact["hits"]
            overlap += actual["matches"]
            short += len(ids) < report["topK"]
            assert len(actual["timesMs"]) == report["repeats"]
            assert all(math.isfinite(time) and time >= 0 for time in actual["timesMs"])
            samples.extend(actual["timesMs"])
        samples.sort()
        assert row["p50Ms"] == samples[math.ceil(len(samples) * .5) - 1]
        assert row["p95Ms"] == samples[math.ceil(len(samples) * .95) - 1]
        assert row["plan"]["Execution Time"] == row["questions"][0]["timesMs"][0]
        assert math.isclose(row["recall"], overlap / (len(questions) * report["topK"]))
        assert row["shortResults"] == short


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/vector-index-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/index-lab", timeout=300) as response:
        report = json.load(response)
    verify(report)
    for source in report["sources"]:
        with urlopen(base + source["url"].split("#")[0], timeout=20) as response:
            assert response.status == 200
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
