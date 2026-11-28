"""Verify candidate identity, returned scores, evidence coverage, and exact context packing."""
import argparse
import json
import math
from pathlib import Path
import unicodedata
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent


def metric(order, expected, top):
    ranks = [i for i, key in enumerate(order[:top], 1) if key in expected]
    return {"found": len(ranks), "recall": len(ranks) / len(expected),
            "reciprocalRank": 1 / ranks[0] if ranks else 0}


def verify(report, baseline):
    assert report["embeddingModel"] == baseline["model"] == "qwen3-embedding:0.6b"
    assert report["judgeModel"] == "qwen2.5:1.5b"
    assert report["passages"] == baseline["passages"]
    assert report["budgets"] == [180, 280, 420]
    for field in ("candidateDepth", "topK"):
        assert report[field] == baseline[field] == 3
    passages = {item["id"]: item for item in report["passages"]}
    mixed = [query for query in baseline["queries"] if query["example"]["id"].startswith("mixed-")]
    assert len(report["cases"]) == len(mixed) == 3

    for case, old in zip(report["cases"], mixed):
        assert case["example"] == old["example"]
        expected = case["example"]["expected"]
        candidates = case["candidates"]
        assert len(candidates) == len(old["fused"])
        order = [item["id"] for item in candidates]
        assert order == [item["id"] for item in old["fused"]]
        for i, (current, previous) in enumerate(zip(candidates, old["fused"]), 1):
            assert current["rrfRank"] == i
            assert math.isclose(current["rrfScore"], previous["score"], abs_tol=1e-12)
            assert type(current["judgeScore"]) is int and 0 <= current["judgeScore"] <= 3

        after = [item["id"] for item in sorted(candidates, key=lambda row: (-row["judgeScore"], row["rrfRank"]))]
        assert case["reranked"] == after
        assert case["before"] == metric(order, expected, report["topK"]) == old["scores"]["fused"]
        assert case["after"] == metric(after, expected, report["topK"])

        items = [{"id": key, "originalId": key, **{field: passages[key][field]
                  for field in ("title", "content", "url")}} for key in after]
        items.insert(1, items[0] | {"id": "mirror:" + items[0]["id"]})
        assert case["contextCandidates"] == items
        assert [(pack["limit"], pack["dedup"]) for pack in case["packed"]] == [
            (limit, dedup) for limit in report["budgets"] for dedup in (False, True)]
        for pack in case["packed"]:
            included = set()
            normalized = set()
            selections = []
            context = ""
            for item in items:
                entry = f"[{item['id']}] {item['title']}\n{item['content']}\n{item['url']}\n\n"
                key = " ".join(unicodedata.normalize("NFKC", item["content"]).split())
                if pack["dedup"] and key in normalized:
                    outcome = "duplicate"
                elif len(entry) > pack["limit"] - len(context):
                    outcome = "budget"
                else:
                    outcome = "included"
                    context += entry
                    normalized.add(key)
                    included.add(item["originalId"])
                selections.append({"id": item["id"], "codePoints": len(entry), "outcome": outcome})

            assert pack["decisions"] == selections
            assert pack["context"] == context and pack["used"] == len(context) <= pack["limit"]
            assert pack["missing"] == [key for key in expected if key not in included]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/rerank-context-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/rerank-lab", timeout=270) as response:
        report = json.load(response)
    baseline = json.loads((ROOT / "docs/06-hybrid-retrieval/evidence/live-smoke.json").read_text())
    verify(report, baseline)
    for url in {p["url"].split("#")[0] for p in report["passages"]}:
        with urlopen(base + url, timeout=20) as response:
            assert response.status == 200
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
