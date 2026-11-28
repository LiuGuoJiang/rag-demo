"""Exercise the real local model, database, HTTP routes and bundled PDF."""
import argparse
import json
from pathlib import Path
from urllib.request import Request, urlopen


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/live-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")

    def request(path, method="GET", payload=None):
        body = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
        request = Request(base + path, data=body, headers={"Content-Type": "application/json"},
                          method=method)
        with urlopen(request, timeout=240) as response:
            return json.load(response)

    initial = request("/api/index")
    imported = request("/api/index", "POST")
    assert [page["page"] for page in imported] == [1, 2, 3]
    assert "重新提交沿用原报销单编号" in imported[1]["content"]
    assert request("/api/index", "POST") == imported

    question = "报销单被退回后怎么重新提交？"
    result = request("/api/ask", "POST", {"question": question})
    first, second = result["hits"]
    assert result["sourcePage"] == first["page"] == 2
    assert first["similarity"] > second["similarity"]
    assert "重新提交" in result["answer"] and "原单" in result["answer"]

    with urlopen(base + "/expense-handbook.pdf", timeout=10) as pdf:
        assert pdf.headers.get_content_type() == "application/pdf"
        assert pdf.read(5) == b"%PDF-"

    evidence = {"initialIndexedPages": len(initial), "indexedPages": imported,
                "question": question, "result": result, "repeatImportKeptSamePages": True,
                "sourcePdfHttpStatus": 200}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
