"""Verify the fixed query comparisons, route decisions, RRF lists, and merged evidence."""
import argparse
import json
import math
from pathlib import Path
import re
import runpy
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
TOKENIZE = runpy.run_path(str(ROOT / "scripts/verify-hybrid-search.py"))["tokens"]
STRATEGIES = ("original", "rewrite", "split", "route")
CODE = re.compile(r"[a-z]{2}-[0-9]{3}")
CLAUSE = re.compile(r"[^？?；;]+[？?；;]*")


def codes(text):
    return sorted({token for token in TOKENIZE(text) if CODE.fullmatch(token)})


def verify_route(step, passages, intents, report):
    decision = step["decision"]
    found_codes = codes(step["input"])
    if found_codes:
        matches = [key for key, passage in passages.items()
                   if key.startswith("hybrid-policy:") and found_codes[0] in list(TOKENIZE(passage["title"]))]
        if len(found_codes) == len(matches) == 1:
            assert decision == {"method": "exact-code", "label": "编号制度", "code": found_codes[0],
                                "scope": matches[0], "scores": []}
            return set(matches)
        assert decision == {"method": "code-fallback", "label": "全库回退", "code": None,
                            "scope": None, "scores": []}
        return passages.keys()

    scores = decision["scores"]
    assert len(scores) == len(intents) and {item["id"] for item in scores} == intents.keys()
    assert scores == sorted(scores, key=lambda item: (-item["similarity"], item["id"]))
    assert all(math.isfinite(item["similarity"]) and abs(item["similarity"]) <= 1.000001 for item in scores)
    best, second = scores[:2]
    assert decision["code"] is None
    if best["similarity"] >= report["minSimilarity"] and best["similarity"] - second["similarity"] >= report["minMargin"]:
        assert decision["method"] == "semantic" and decision["scope"] == best["id"]
        assert decision["label"] == intents[best["id"]]["label"]
        return {key for key in passages if key.startswith(best["id"] + ":")}
    assert (decision["method"], decision["label"], decision["scope"]) == ("semantic-fallback", "全库回退", None)
    return passages.keys()


def verify_rrf(step, scope, report):
    by_route = []
    for name in ("keyword", "dense"):
        hits = step[name]
        assert len(hits) <= report["candidateDepth"]
        assert len({hit["id"] for hit in hits}) == len(hits)
        assert all(hit["id"] in scope and math.isfinite(hit["score"]) for hit in hits)
        assert hits == sorted(hits, key=lambda item: (-item["score"], item["id"]))
        by_route.append({hit["id"]: i for i, hit in enumerate(hits, 1)})
    keyword, dense = by_route
    assert len(dense) == min(len(scope), report["candidateDepth"])
    scores = {key: sum(1 / (report["rankConstant"] + rank[key]) for rank in by_route if key in rank)
              for key in keyword.keys() | dense.keys()}
    expected = sorted(scores, key=lambda key: (-scores[key], key))[:report["topK"]]
    assert [item["id"] for item in step["fused"]] == expected
    for hit in step["fused"]:
        key = hit["id"]
        assert math.isclose(hit["score"], scores[key], abs_tol=1e-12)
        assert (hit["keywordRank"], hit["denseRank"]) == (keyword.get(key), dense.get(key))
    return expected


def verify(report, baseline):
    for field in ("model", "dimensions", "candidateDepth", "topK", "rankConstant", "passages"):
        assert report[field] == baseline[field]
    assert (report["minSimilarity"], report["minMargin"]) == (.44, .04)
    assert len(report["cases"]) == len(baseline["queries"]) == 9
    passages = {item["id"]: item for item in report["passages"]}
    intents = {item["id"]: item for item in report["intents"]}
    assert intents.keys() == {"expense-handbook", "receipt-policy", "travel-faq"}

    for case, previous in zip(report["cases"], baseline["queries"]):
        example = case["example"]
        assert example == previous["example"]
        groups = {item["id"]: item for item in case["strategies"]}
        assert tuple(groups) == STRATEGIES
        original = example["question"]
        parts = [part.strip() for part in CLAUSE.findall(original) if part.strip()]
        assert len(parts) == (2 if example["id"].startswith("mixed-") else 1)
        assert [step["input"] for step in groups["original"]["steps"]] == [original]
        rewrites = [step["input"] for step in groups["rewrite"]["steps"]]
        assert len(rewrites) == 1 and rewrites[0] != original and codes(rewrites[0]) == codes(original)
        assert all([step["input"] for step in groups[name]["steps"]] == parts for name in ("split", "route"))

        for name, result in groups.items():
            lists = []
            for step in result["steps"]:
                if name == "route":
                    scope = verify_route(step, passages, intents, report)
                else:
                    assert step["decision"] is None
                    scope = passages.keys()
                lists.append(verify_rrf(step, scope, report))
            merged = list(dict.fromkeys(
                hits[rank] for rank in range(report["topK"]) for hits in lists if rank < len(hits)
            ))[:report["topK"]]
            assert result["ranked"] == merged
            relevant_ranks = [i for i, key in enumerate(merged, 1) if key in example["expected"]]
            assert result["metric"] == {
                "found": len(relevant_ranks),
                "recall": len(relevant_ranks) / len(example["expected"]),
                "reciprocalRank": 1 / relevant_ranks[0] if relevant_ranks else 0,
            }
            assert result["missing"] == [key for key in example["expected"] if key not in merged]

        assert groups["original"]["ranked"] == [hit["id"] for hit in previous["fused"][:report["topK"]]]
        assert groups["original"]["metric"] == previous["scores"]["fused"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/query-plan-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/query-plan-lab", timeout=270) as response:
        report = json.load(response)
    baseline = json.loads((ROOT / "docs/06-hybrid-retrieval/evidence/live-smoke.json").read_text())
    verify(report, baseline)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
