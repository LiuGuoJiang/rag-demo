"""Run or replay the fixed Graph RAG comparison using the lesson 10 citation rules."""
import argparse
from collections import deque
import hashlib
import json
from pathlib import Path
import runpy
from statistics import mean

ROOT = Path(__file__).resolve().parent.parent
LESSON = ROOT / "docs/extension-graph-rag"
EVALUATION = runpy.run_path(str(ROOT / "scripts/verify-evaluation.py"))
ROUTES = ("vector", "graph")
RAW_KEYS = ("setup", "questionsSha256", "graphSha256", "verifiedSources", "runs")


def configuration():
    questions = (LESSON / "questions.json").read_bytes()
    edges = (ROOT / "src/main/resources/samples/clause-graph.json").read_bytes()
    return json.loads(questions), json.loads(edges), hashlib.sha256(questions).hexdigest(), hashlib.sha256(edges).hexdigest()


def run(base, questions, question_hash, graph_hash):
    fetch = EVALUATION["fetch"]
    endpoint = "/api/graph-rag-lab"
    with fetch(base, endpoint) as response:
        setup = json.load(response)
    verified = EVALUATION["verified_sources"](base, setup["passages"])
    results = []
    for case in questions:
        with fetch(base, endpoint, {"question": case["question"]}) as response:
            results.append(json.load(response))
        print(case["id"], flush=True)
    return {
        "setup": setup, "questionsSha256": question_hash, "graphSha256": graph_hash,
        "verifiedSources": verified, "runs": results,
    }


def expect_paths(ranked, edges, top, max_hops):
    selected = {ranked[0]: {"id": ranked[0], "origin": "seed", "path": []}}
    queue = deque(selected.values())
    while queue and len(selected) < top:
        previous = queue.popleft()
        if len(previous["path"]) == max_hops:
            continue
        for edge in edges:
            if edge["from"] != previous["id"] or edge["to"] in selected:
                continue
            item = {"id": edge["to"], "origin": "graph", "path": previous["path"] + [edge]}
            selected[item["id"]] = item
            queue.append(item)
            if len(selected) == top:
                break
    for source_id in ranked:
        if len(selected) == top:
            break
        selected.setdefault(source_id, {"id": source_id, "origin": "vector-fill", "path": []})
    return list(selected.values())


def score_route(question, result, passages, verified):
    raw = result["rawDraft"]
    status, proposed = EVALUATION["parse"](raw)
    if status != "invalid":
        aliases = {str(i): id_ for i, id_ in enumerate(result["candidates"], 1)}
        answer = json.dumps({
            "status": status, "citations": [
                {**row, "sourceId": aliases.get(row["sourceId"], "")} for row in proposed
            ],
        })
    else:
        answer = raw
    metrics = EVALUATION["score"](question, {"top": result["candidates"], "answer": answer}, passages, verified)
    for metric, original in zip(metrics["citations"], proposed):
        metric["alias"] = original["sourceId"]
    return metrics


def summarize(cases, route):
    metrics = [case["routes"][route] for case in cases]
    total = sum(len(case["facts"]) for case in cases)
    citations = sum(len(item["citations"]) for item in metrics)
    supported = sum(item["supportedCitations"] for item in metrics)
    return {
        "route": route, "recall": mean(item["recall"] for item in metrics),
        "coveredFacts": sum(item["coveredFacts"] for item in metrics), "goldFacts": total,
        "supportedCitations": supported, "emittedCitations": citations,
        "citationPrecision": supported / citations if citations else None,
    }


def evaluate(raw, questions, edges, question_hash, graph_hash):
    assert raw["questionsSha256"] == question_hash and raw["graphSha256"] == graph_hash
    assert len({case["id"] for case in questions}) == len(questions) == len(raw["runs"])
    setup = raw["setup"]
    earlier = json.loads((ROOT / "docs/08-reranking-context/evidence/live-smoke.json").read_text(encoding="utf-8"))
    assert setup["passages"] == earlier["passages"]
    assert setup["embeddingModel"] == "qwen3-embedding:0.6b" and setup["dimensions"] == 1024
    assert setup["chatModel"] == "qwen2.5:1.5b"
    assert setup["topK"] == 3 and setup["maxHops"] == 2 and setup["edges"] == edges
    passages = {p["id"]: p for p in setup["passages"]}
    verified = set(raw["verifiedSources"])
    assert verified == set(passages)
    for edge in edges:
        assert edge["fromQuote"] in passages[edge["from"]]["content"]
        assert edge["toQuote"] in passages[edge["to"]]["content"]
    cases = []
    for question, row in zip(questions, raw["runs"]):
        assert row["question"] == question["question"]
        assert len({fact["label"] for fact in question["facts"]}) == len(question["facts"])
        for fact in question["facts"]:
            passage = passages[fact["sourceId"]]
            assert fact["url"] == passage["url"] and fact["span"] in passage["content"]
        ranks = row["vectorRanks"]
        assert ranks == sorted(ranks, key=lambda result: (-result["score"], result["id"]))
        ranked = [candidate["id"] for candidate in ranks]
        assert len(ranked) == len(passages) and set(ranked) == set(passages)
        assert row["vector"]["candidates"] == ranked[:setup["topK"]]
        assert row["graphPaths"] == expect_paths(ranked, edges, setup["topK"], setup["maxHops"])
        assert row["graph"]["candidates"] == [path["id"] for path in row["graphPaths"]]
        assert all(row[route]["rawDraft"].strip() for route in ROUTES)
        routes = {route: score_route(question, row[route], passages, verified) for route in ROUTES}
        cases.append({**question, "routes": routes})
    return {**raw, "cases": cases, "summary": [summarize(cases, route) for route in ROUTES]}


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--base-url", default="http://127.0.0.1:18474")
    args.add_argument("--replay", type=Path, help="recompute paths and metrics from a saved response")
    args.add_argument("--output", type=Path, default=Path("artifacts/graph-rag.json"))
    options = args.parse_args()
    questions, edges, question_hash, graph_hash = configuration()
    if options.replay:
        saved = json.loads(options.replay.read_text(encoding="utf-8"))
        raw = {key: saved[key] for key in RAW_KEYS}
    else:
        raw = run(options.base_url.rstrip("/"), questions, question_hash, graph_hash)
    report = evaluate(raw, questions, edges, question_hash, graph_hash)
    options.output.parent.mkdir(parents=True, exist_ok=True)
    options.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(options.output)


if __name__ == "__main__":
    main()
