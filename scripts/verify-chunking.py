"""Check the running lesson 3 report and save the actual embedding results."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from urllib.request import urlopen

CONFIGURATIONS = [
    ("page", None, 0), ("paragraph", None, 0), ("heading", None, 0),
    ("fixed-64-0", 64, 0), ("fixed-112-0", 112, 0),
    ("fixed-176-0", 176, 0), ("fixed-112-24", 112, 24),
]


def verify(report, pdf):
    assert report["model"] == "qwen3-embedding:0.6b"
    assert report["paragraphCount"] == 12
    assert pdf.startswith(b"%PDF-")
    outcomes = report["outcomes"]
    assert [(row["plan"]["id"], row["plan"]["size"], row["plan"]["overlap"])
            for row in outcomes] == CONFIGURATIONS
    assert [len(row["plan"]["chunks"]) for row in outcomes[:3]] == [3, 12, 4]

    canonical = "".join(chunk["text"] for chunk in outcomes[4]["plan"]["chunks"])
    assert len(canonical) == report["corpusLength"]
    paragraphs = {
        chunk["origins"][0]["paragraph"]: chunk["origins"][0]
        for chunk in outcomes[1]["plan"]["chunks"] if len(chunk["origins"]) == 1
    }
    assert len(paragraphs) == 12
    assert {origin["page"] for origin in paragraphs.values()} == {1, 2, 3}
    assert {origin["page"] for origin in outcomes[2]["plan"]["chunks"][0]["origins"]} == {1, 2}

    for row in outcomes:
        plan = row["plan"]
        chunks = plan["chunks"]
        assert [chunk["number"] for chunk in chunks] == list(range(1, len(chunks) + 1))
        assert chunks[0]["start"] == 0 and chunks[-1]["end"] == len(canonical)
        lengths = []
        for chunk in chunks:
            start, end = chunk["start"], chunk["end"]
            assert 0 <= start < end <= len(canonical)
            assert canonical[start:end] == chunk["text"]
            lengths.append(end - start)
            expected = [
                original | {"start": max(start, original["start"]), "end": min(end, original["end"])}
                for original in paragraphs.values()
                if original["start"] < end and original["end"] > start
            ]
            assert chunk["origins"] == expected
            assert all(x["url"] == f"{report['source']}#page={x['page']}" for x in expected)
        assert row["maxLength"] == max(lengths) and row["totalLength"] == sum(lengths)
        boundaries = [left["end"] - right["start"] for left, right in zip(chunks, chunks[1:])]
        assert row["repeatedChars"] == sum(max(0, delta) for delta in boundaries)
        if plan["size"] is not None:
            assert all(delta == plan["overlap"] for delta in boundaries)
            assert max(lengths) <= plan["size"]

        for question in row["questions"]:
            hits = question["hits"]
            assert len(hits) == 2
            assert all(1 <= hit["chunk"] <= len(chunks) for hit in hits)
            assert all(math.isfinite(hit["similarity"]) for hit in hits)
            assert hits[0]["similarity"] >= hits[1]["similarity"]
            selected = [chunks[hit["chunk"] - 1]["text"] for hit in hits]
            evidence = question["evidence"]
            assert question["missingTopOne"] == [phrase for phrase in evidence if phrase not in selected[0]]
            assert question["missingTopTwo"] == [phrase for phrase in evidence
                                                if not any(phrase in text for text in selected)]
            assert question["oneChunkCanCover"] == any(
                all(phrase in chunk["text"] for phrase in evidence) for chunk in chunks)

    assert len(outcomes[0]["questions"]) == 3
    assert all([(q["question"], q["evidence"]) for q in row["questions"]] ==
               [(q["question"], q["evidence"]) for q in outcomes[0]["questions"]] for row in outcomes)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/chunking-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/chunking", timeout=270) as response:
        report = json.load(response)
    with urlopen(base + "/samples/chunking-policy.pdf", timeout=20) as response:
        assert response.headers.get_content_type() == "application/pdf"
        pdf = response.read()
    source = Path(__file__).resolve().parent.parent / "src/main/resources/static/samples/chunking-policy.pdf"
    assert pdf == source.read_bytes()
    verify(report, pdf)
    evidence = {"sourceSha256": hashlib.sha256(pdf).hexdigest(), "report": report}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
