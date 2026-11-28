"""Recompute keyword scores, reciprocal rank fusion and metrics for the running lesson 6 lab."""
import argparse
from collections import Counter
import json
import math
from pathlib import Path
import re
import unicodedata
from urllib.request import urlopen

WORD_OR_HAN = re.compile(r"([\u3400-\u4dbf\u4e00-\u9fff]+)|[a-z0-9]+(?:[-._][a-z0-9]+)*")
EXPECTED = {
    "code-1": ["hybrid-policy:1"],
    "code-2": ["hybrid-policy:3"],
    "code-3": ["hybrid-policy:5"],
    "paraphrase-1": ["expense-handbook:2"],
    "paraphrase-2": ["travel-faq:1"],
    "paraphrase-3": ["receipt-policy:1"],
    "mixed-1": ["hybrid-policy:1", "travel-faq:1"],
    "mixed-2": ["hybrid-policy:3", "expense-handbook:2"],
    "mixed-3": ["hybrid-policy:5", "receipt-policy:1"],
}
ROUTES = ("keyword", "dense", "fused")


def tokens(text):
    # The fixture corpus uses only BMP Han characters.
    for match in WORD_OR_HAN.finditer(unicodedata.normalize("NFKC", text).lower()):
        term = match[0]
        if match[1] and len(term) > 1:
            yield from (term[i:i + 2] for i in range(len(term) - 1))
        else:
            yield term


def verify(report):
    assert (report["model"], report["dimensions"]) == ("qwen3-embedding:0.6b", 1024)
    assert (report["k1"], report["b"], report["rankConstant"]) == (1.2, .75, 60)
    top = report["topK"]
    depth = report["candidateDepth"]
    assert (top, depth) == (3, 3)

    passages = {p["id"]: p for p in report["passages"]}
    assert len(passages) == len(report["passages"]) == 13
    assert Counter(p["format"] for p in passages.values()) == {"PDF": 3, "Markdown": 2, "HTML": 8}
    counts = {key: Counter(tokens(p["title"] + "\n" + p["content"])) for key, p in passages.items()}
    lengths = {key: sum(terms.values()) for key, terms in counts.items()}
    average = sum(lengths.values()) / len(lengths)
    document_frequency = Counter(word for terms in counts.values() for word in terms)

    assert [q["example"]["id"] for q in report["queries"]] == list(EXPECTED)
    for result in report["queries"]:
        example = result["example"]
        query_terms = list(dict.fromkeys(tokens(example["question"])))
        assert query_terms == result["terms"]
        expected = EXPECTED[example["id"]]
        assert example["expected"] == expected and set(expected) <= passages.keys()

        scores = {}
        for key, terms in counts.items():
            scale = report["k1"] * (1 - report["b"] + report["b"] * lengths[key] / average)
            score = 0
            for term in query_terms:
                if terms[term]:
                    df = document_frequency[term]
                    idf = math.log1p((len(passages) - df + 0.5) / (df + 0.5))
                    score += idf * terms[term] * (report["k1"] + 1) / (terms[term] + scale)
            if score > 0:
                scores[key] = score

        assert [hit["id"] for hit in result["keyword"]] == sorted(scores, key=lambda key: (-scores[key], key))
        assert all(math.isclose(hit["score"], scores[hit["id"]], abs_tol=1e-12) for hit in result["keyword"])
        assert len(result["dense"]) == len(passages)
        assert {hit["id"] for hit in result["dense"]} == passages.keys()
        assert all(math.isfinite(hit["score"]) and abs(hit["score"]) <= 1.000001 for hit in result["dense"])
        assert result["dense"] == sorted(result["dense"], key=lambda hit: (-hit["score"], hit["id"]))

        keyword = {hit["id"]: i for i, hit in enumerate(result["keyword"][:depth], 1)}
        dense = {hit["id"]: i for i, hit in enumerate(result["dense"][:depth], 1)}
        fused = {}
        for key in keyword.keys() | dense.keys():
            fused[key] = sum(1 / (report["rankConstant"] + ranks[key]) for ranks in (keyword, dense) if key in ranks)
        assert [hit["id"] for hit in result["fused"]] == sorted(fused, key=lambda key: (-fused[key], key))
        for hit in result["fused"]:
            key = hit["id"]
            assert math.isclose(hit["score"], fused[key], abs_tol=1e-12)
            assert (hit["keywordRank"], hit["denseRank"]) == (keyword.get(key), dense.get(key))

        for route in ROUTES:
            ranks = [i for i, hit in enumerate(result[route][:top], 1) if hit["id"] in expected]
            assert result["scores"][route] == {
                "found": len(ranks), "recall": len(ranks) / len(expected),
                "reciprocalRank": 1 / ranks[0] if ranks else 0,
            }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/hybrid-search-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/hybrid-lab", timeout=270) as response:
        report = json.load(response)
    verify(report)
    for source in {p["url"].split("#")[0] for p in report["passages"]}:
        with urlopen(base + source, timeout=20) as response:
            assert response.status == 200
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
