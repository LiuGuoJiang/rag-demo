"""Run the local evaluation or recompute metrics from a recorded run (Python 3.9+)."""
import argparse
import hashlib
from html.parser import HTMLParser
import json
import math
from pathlib import Path
from statistics import mean
from time import perf_counter_ns
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parent.parent
LESSON = ROOT / "docs/10-evaluation-baseline"
STRATEGIES = ("DENSE", "HYBRID", "RERANK")
METRICS = ("recall", "reciprocalRank", "citationPrecision", "citationCoverage")


def load_gold():
    data = (LESSON / "questions.json").read_bytes()
    gold = json.loads(data)
    questions = gold["questions"]
    assert len({case["id"] for case in questions}) == len(questions)
    assert all(len({fact["label"] for fact in case["facts"]}) == len(case["facts"]) for case in questions)
    return gold, hashlib.sha256(data).hexdigest()


def fetch(base, path, payload=None):
    body = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
    return urlopen(Request(base + path, data=body, headers={"Content-Type": "application/json"}), timeout=180)


class Heading(HTMLParser):
    def __init__(self, anchor):
        super().__init__()
        self.anchor = anchor
        self.found = False
        self.in_section = False
        self.text = []

    def handle_starttag(self, tag, attrs):
        if tag == "h2":
            self.in_section = dict(attrs).get("id") == self.anchor
            self.found |= self.in_section

    def handle_data(self, text):
        if self.in_section:
            self.text.append(text)


def verified_sources(base, passages):
    valid = []
    handbook = (ROOT / "src/main/resources/static/expense-handbook.pdf").read_bytes()
    for passage in passages:
        url, anchor = passage["url"].split("#", 1)
        with fetch(base, url) as response:
            body = response.read()
            mime = response.headers.get_content_type()
        if passage["format"] == "PDF":
            assert mime == "application/pdf" and body == handbook
            assert anchor == "page=" + passage["id"].split(":")[1]
        else:
            heading = Heading(anchor)
            heading.feed(body.decode("utf-8"))
            text = " ".join("".join(heading.text).split())
            assert mime == "text/html" and heading.found and passage["title"] in text, passage["id"]
            assert all(line in text for line in passage["content"].splitlines()), passage["id"]
        valid.append(passage["id"])
    return valid


def run_live(base, gold, digest, repetitions):
    path = "/api/evaluation-lab"
    with fetch(base, path) as response:
        setup = json.load(response)
    sources = verified_sources(base, setup["passages"])

    def run_query(question, strategy):
        start = perf_counter_ns()
        with fetch(base, path, {"strategy": strategy, "question": question}) as response:
            body = response.read()
        elapsed = perf_counter_ns() - start
        return {"response": json.loads(body), "httpNanos": elapsed}

    cases = {q["id"]: {strategy: [] for strategy in STRATEGIES} for q in gold["questions"]}
    warmup_question = "查看报销审批记录"
    for strategy in STRATEGIES:
        run_query(warmup_question, strategy)
    for attempt in range(repetitions):
        for index, case in enumerate(gold["questions"]):
            offset = (attempt + index) % len(STRATEGIES)
            for strategy in STRATEGIES[offset:] + STRATEGIES[:offset]:
                cases[case["id"]][strategy].append(run_query(case["question"], strategy))
            print(f"{attempt + 1}/{repetitions} {case['id']}", flush=True)
    return {
        "setup": setup, "datasetVersion": gold["version"], "datasetSha256": digest, "repetitions": repetitions,
        "warmupQuestion": warmup_question, "verifiedSources": sources, "runs": cases,
    }


def verify_order(result, setup, passages, strategy):
    assert result["strategy"] == strategy
    dense, keyword = result["dense"], result["keyword"]
    assert {item["id"] for item in dense} == set(passages) and len(dense) == len(passages)
    for hits in (dense, keyword):
        assert hits == sorted(hits, key=lambda item: (-item["score"], item["id"]))
        assert all(item["id"] in passages and math.isfinite(item["score"]) for item in hits)
        assert len({hit["id"] for hit in hits}) == len(hits)
    depth, constant = setup["candidateDepth"], setup["rankConstant"]
    if strategy == "DENSE":
        assert not keyword and not result["fused"] and not result["judged"]
        order = [hit["id"] for hit in dense]
    else:
        assert all(hit["score"] > 0 for hit in keyword)
        keyword_ranks, dense_ranks = (
            {hit["id"]: i for i, hit in enumerate(hits[:depth], 1)} for hits in (keyword, dense)
        )
        expected = {}
        for key in keyword_ranks.keys() | dense_ranks.keys():
            ranks = [item.get(key) for item in (keyword_ranks, dense_ranks)]
            expected[key] = sum(1 / (constant + rank) for rank in ranks if rank is not None)
        order = sorted(expected, key=lambda key: (-expected[key], key))
        assert [item["id"] for item in result["fused"]] == order
        for row in result["fused"]:
            key = row["id"]
            assert math.isclose(row["score"], expected[key], abs_tol=1e-12)
            assert row["keywordRank"] == keyword_ranks.get(key) and row["denseRank"] == dense_ranks.get(key)
        if strategy == "RERANK":
            assert [(row["id"], row["rrfRank"], row["rrfScore"]) for row in result["judged"]] == [
                (key, pos, expected[key]) for pos, key in enumerate(order, 1)
            ]
            assert all(type(row["judgeScore"]) is int and 0 <= row["judgeScore"] <= 3 for row in result["judged"])
            order = [row["id"] for row in sorted(result["judged"], key=lambda row: (-row["judgeScore"], row["rrfRank"]))]
        else:
            assert not result["judged"]
    assert result["top"] == order[:setup["topK"]]


def parse(raw):
    try:
        value = json.loads(raw)
    except json.JSONDecodeError:
        return "invalid", []
    if not isinstance(value, dict) or set(value) != {"status", "citations"}:
        return "invalid", []
    citations = value["citations"]
    if value["status"] not in ("answered", "insufficient") or not isinstance(citations, list) or len(citations) > 6:
        return "invalid", []
    if any(not isinstance(row, dict) or set(row) != {"sourceId", "quote"} or
           any(not isinstance(v, str) for v in row.values()) for row in citations):
        return "invalid", []
    return value["status"], citations


def score(question, response, passages, verified):
    facts = question["facts"]
    relevant = {fact["sourceId"] for fact in facts}
    matches = [rank for rank, key in enumerate(response["top"], 1) if key in relevant]
    first = matches[0] if matches else None
    status, proposed = parse(response["answer"])
    citations = []
    covered = set()
    for citation in proposed:
        key, quote = citation["sourceId"], citation["quote"].strip()
        source = passages.get(key)
        labels = []
        if key not in response["top"]:
            outcome = "outside-context"
        elif key not in verified:
            outcome = "unlocatable"
        elif not quote or quote not in source["content"]:
            outcome = "quote-mismatch"
        else:
            labels = [fact["label"] for fact in facts if fact["sourceId"] == key and fact["span"] in quote]
            outcome = "supported" if labels else "off-target"
        covered.update(labels)
        citations.append({**citation, "url": source["url"] if source and key in response["top"] else None,
                          "outcome": outcome, "matchedFacts": labels})
    supported = sum(row["outcome"] == "supported" for row in citations)
    return {
        "hits": len(matches), "recall": len(matches) / len(relevant) if relevant else None,
        "firstRank": first, "reciprocalRank": (1 / first if first else 0) if relevant else None,
        "draftStatus": status, "citations": citations, "supportedCitations": supported,
        "citationPrecision": supported / len(citations) if citations else None,
        "citationCoverage": len(covered) / len(facts) if facts else None, "coveredFacts": len(covered),
        "abstained": status == "insufficient" and not citations if not facts else None,
    }


def maybe_ratio(numerator, denominator):
    return numerator / denominator if denominator else None


def percentiles(values):
    ordered = sorted(values)
    return {key: ordered[math.ceil(p * len(ordered)) - 1] / 1_000_000 for key, p in (("p50", .50), ("p95", .95))}


def summarize(cases, strategy):
    results = [case["routes"][strategy] for case in cases]
    metrics = [result["metrics"] for result in results]
    positives = [m for m in metrics if m["recall"] is not None]
    supported = sum(m["supportedCitations"] for m in metrics)
    emitted = sum(len(m["citations"]) for m in metrics)
    covered = sum(m["coveredFacts"] for m in metrics)
    total_facts = sum(len(case["facts"]) for case in cases)
    timings = [t for result in results for t in result["timings"]]
    return {
        "strategy": strategy, "recall": mean(m["recall"] for m in positives) if positives else None,
        "mrr": mean(m["reciprocalRank"] for m in positives) if positives else None,
        "supportedCitations": supported, "emittedCitations": emitted, "citationPrecision": maybe_ratio(supported, emitted),
        "coveredFacts": covered, "goldFacts": total_facts, "citationCoverage": maybe_ratio(covered, total_facts),
        "abstentions": sum(m["abstained"] is True for m in metrics),
        "noAnswerCases": sum(not case["facts"] for case in cases),
        "timingSamples": len(timings),
        "retrievalMs": percentiles([t["retrievalNanos"] for t in timings]),
        "httpMs": percentiles([t["httpNanos"] for t in timings]),
    }


def evaluate(raw, gold, digest):
    assert raw["datasetVersion"] == gold["version"] and raw["datasetSha256"] == digest
    setup = raw["setup"]
    historical = json.loads((ROOT / "docs/08-reranking-context/evidence/live-smoke.json").read_text(encoding="utf-8"))
    assert setup["passages"] == historical["passages"]
    assert setup["topK"] == setup["candidateDepth"] == 3 and setup["rankConstant"] == 60
    assert setup["embeddingModel"] == "qwen3-embedding:0.6b" and setup["dimensions"] == 1024
    assert setup["chatModel"] == "qwen2.5:1.5b"
    passages = {p["id"]: p for p in setup["passages"]}
    verified = set(raw["verifiedSources"])
    assert verified == set(passages)
    assert set(raw["runs"]) == {q["id"] for q in gold["questions"]}

    cases = []
    regressions = []
    for question in gold["questions"]:
        for fact in question["facts"]:
            source = passages[fact["sourceId"]]
            assert fact["url"] == source["url"] and fact["span"] in source["content"], (question["id"], fact)
        routes = {}
        for strategy in STRATEGIES:
            runs = raw["runs"][question["id"]][strategy]
            assert len(runs) == raw["repetitions"] > 0
            timing = []
            outputs = []
            for run in runs:
                response = run["response"]
                verify_order(response, setup, passages, strategy)
                t = response["timing"]
                assert 0 < t["embeddingNanos"] <= t["retrievalNanos"] <= t["answerNanos"]
                assert run["httpNanos"] > t["answerNanos"]
                timing.append({**t, "httpNanos": run["httpNanos"]})
                outputs.append(score(question, response, passages, verified))
            routes[strategy] = {
                "metrics": outputs[0], "timings": timing,
                "outputChanged": any(m != outputs[0] or r["response"]["top"] != runs[0]["response"]["top"]
                                     for m, r in zip(outputs, runs)),
            }
        for old, new in zip(STRATEGIES, STRATEGIES[1:]):
            before, after = (routes[key]["metrics"] for key in (old, new))
            declined = [key for key in METRICS if before[key] is not None and after[key] is not None
                        and after[key] < before[key]]
            if before["abstained"] and not after["abstained"]:
                declined.append("abstained")
            if declined:
                regressions.append({"caseId": question["id"], "from": old, "to": new, "metrics": declined})
        cases.append({**question, "routes": routes})
    kinds = list(dict.fromkeys(case["kind"] for case in cases))
    return {
        **raw, "cases": cases, "summary": [summarize(cases, strategy) for strategy in STRATEGIES],
        "slices": {kind: [summarize([c for c in cases if c["kind"] == kind], strategy)
                          for strategy in STRATEGIES] for kind in kinds},
        "regressions": regressions,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--repetitions", type=int, default=3)
    parser.add_argument("--replay", type=Path, help="recalculate metrics from a previous report without calling models")
    parser.add_argument("--output", type=Path, default=Path("artifacts/evaluation.json"))
    args = parser.parse_args()
    if args.repetitions < 1:
        parser.error("--repetitions must be at least 1")
    gold, digest = load_gold()
    if args.replay:
        saved = json.loads(args.replay.read_text(encoding="utf-8"))
        raw = {key: saved[key] for key in (
            "setup", "datasetVersion", "datasetSha256", "repetitions", "warmupQuestion", "verifiedSources", "runs"
        )}
    else:
        raw = run_live(args.base_url.rstrip("/"), gold, digest, args.repetitions)
    report = evaluate(raw, gold, digest)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
