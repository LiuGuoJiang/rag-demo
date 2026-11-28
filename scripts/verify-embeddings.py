"""Check the running lesson 4 report by recalculating cosine from its full vectors."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
EXPECTED = {
    "return-exact": ("原词", 1),
    "return-paraphrase": ("同义改写", 1),
    "receipt-exact": ("原词", 2),
    "receipt-paraphrase": ("同义改写", 2),
    "unrelated": ("无关问题", None),
    "unsupported": ("资料无答案", None),
}


def summarize(report, pdf):
    previous = json.loads((ROOT / "docs/03-text-chunking/evidence/live-smoke.json").read_text())
    digest = hashlib.sha256(pdf).hexdigest()
    assert digest == previous["sourceSha256"]
    assert report["source"] == previous["report"]["source"]
    assert pdf == (ROOT / ("src/main/resources/static" + report["source"])).read_bytes()
    assert report["model"] == "qwen3-embedding:0.6b"
    assert report["dimensions"] == 1024
    documents = report["documents"]
    chunks = [doc["chunk"] for doc in documents]
    heading = next(row["plan"] for row in previous["report"]["outcomes"] if row["plan"]["id"] == "heading")
    assert chunks == heading["chunks"]
    assert [q["example"]["id"] for q in report["queries"]] == list(EXPECTED)

    def norm(vector):
        assert len(vector) == report["dimensions"]
        assert all(math.isfinite(value) for value in vector)
        length = math.sqrt(math.fsum(value * value for value in vector))
        assert math.isclose(length, 1.0, abs_tol=1e-6)
        return length

    norms = {doc["chunk"]["number"]: norm(doc["vector"]) for doc in documents}
    query_summaries = []
    for query in report["queries"]:
        example = query["example"]
        assert (example["kind"], example["expectedChunk"]) == EXPECTED[example["id"]]
        question_vector = query["vector"]
        qnorm = norm(question_vector)
        matches = query["matches"]
        assert len(matches) == len(documents)
        by_chunk = {match["chunk"]: match["comparison"] for match in matches}
        assert by_chunk.keys() == norms.keys()
        scores = {}
        for doc in documents:
            number = doc["chunk"]["number"]
            dot = math.fsum(q * d for q, d in zip(question_vector, doc["vector"]))
            similarity = dot / (qnorm * norms[number])
            scores[number] = similarity
            for field, value in (("dot", dot), ("queryNorm", qnorm),
                                 ("documentNorm", norms[number]), ("similarity", similarity)):
                assert math.isclose(by_chunk[number][field], value, abs_tol=1e-7), (example["id"], field)
        expected_order = sorted(scores, key=lambda number: (-scores[number], number))
        assert [match["chunk"] for match in matches] == expected_order, example["id"]
        query_summaries.append({
            "example": example,
            "vectorFirstSix": question_vector[:6],
            "matches": matches,
        })

    return {
        "sourceSha256": digest,
        "model": report["model"],
        "dimensions": report["dimensions"],
        "source": report["source"],
        "queryPrefix": report["queryPrefix"],
        "chunks": chunks,
        "queries": query_summaries,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/embedding-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/embedding-lab", timeout=270) as response:
        report = json.load(response)
    with urlopen(base + "/samples/chunking-policy.pdf", timeout=20) as response:
        assert response.headers.get_content_type() == "application/pdf"
        pdf = response.read()
    summary = summarize(report, pdf)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
