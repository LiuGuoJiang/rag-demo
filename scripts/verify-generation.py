"""Check every displayed citation and model-quote verdict against the lesson fixtures."""
import argparse
from html.parser import HTMLParser
import json
from pathlib import Path
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
SAMPLES = ROOT / "src/main/resources/static"
CONFLICT_LINE = "出差结束后，在十个工作日内提交差旅预支款核销材料。"
FIXTURES = {
    "supported": (
        ("expense-handbook:2",),
        "answered",
        {
            "提交位置": [
                ("expense-handbook:2", "原单底部", "检查修改后的内容，在原单底部点击「重新提交」。")
            ],
            "报销单编号": [("expense-handbook:2", "沿用原编号", "重新提交沿用原报销单编号。")],
        },
    ),
    "conflict": (
        ("travel-faq:2", "generation-conflict:1"),
        "conflict",
        {
            "核销材料期限": [
                ("travel-faq:2", "五个工作日", "出差结束后，在五个工作日内提交差旅预支款核销材料。"),
                ("generation-conflict:1", "十个工作日", CONFLICT_LINE),
            ],
        },
    ),
    "missing": (("expense-handbook:3", "receipt-policy:1"), "insufficient", {"到账天数": []}),
}


class HtmlSection(HTMLParser):
    def __init__(self, anchor):
        super().__init__()
        self.anchor = anchor
        self.matched = False
        self.current = False
        self.text = []

    def handle_starttag(self, tag, attrs):
        if tag == "h2":
            self.current = dict(attrs).get("id") == self.anchor
            self.matched |= self.current

    def handle_data(self, text):
        if self.current:
            self.text.append(text)


def verify_origin(base, source):
    path, anchor = source["url"].split("#", 1)
    with urlopen(base + path, timeout=20) as response:
        body = response.read()
        if source["format"] == "PDF":
            assert response.headers.get_content_type() == "application/pdf"
            assert body == (SAMPLES / "expense-handbook.pdf").read_bytes()
            assert anchor == "page=" + source["id"].split(":")[1]
            return
        assert response.headers.get_content_type() == "text/html"
    section = HtmlSection(anchor)
    section.feed(body.decode("utf-8"))
    text = " ".join("".join(section.text).split())
    assert section.matched and source["title"] in text, source["id"]
    for line in source["content"].splitlines():
        assert line in text, (source["id"], line)


def parse_draft(raw):
    try:
        draft = json.loads(raw)
    except json.JSONDecodeError:
        return "invalid", []
    if not isinstance(draft, dict) or set(draft) != {"status", "claims"}:
        return "invalid", []
    if draft["status"] not in ("answered", "conflict", "insufficient"):
        return "invalid", []
    claims = draft["claims"]
    if not isinstance(claims, list) or len(claims) > 8 or any(
        not isinstance(claim, dict) or set(claim) != {"field", "sourceId", "quote"}
        or any(not isinstance(value, str) for value in claim.values())
        for claim in claims
    ):
        return "invalid", []
    return draft["status"], claims


def verify_case(base, case, baseline):
    ids, expected_status, fields = FIXTURES[case["id"]]
    assert case["question"] and case["plainOutput"].strip() and case["structuredOutput"].strip()
    context = {source["id"]: source for source in case["context"]}
    assert tuple(context) == ids
    for key, source in context.items():
        assert source == baseline[key], key
        verify_origin(base, source)

    draft_status, claims = parse_draft(case["structuredOutput"])
    assert case["draftStatus"] == draft_status
    expected_checks = []
    verified = set()
    for claim in claims:
        field, source_id, quote = claim["field"], claim["sourceId"], claim["quote"].strip()
        if source_id not in context:
            outcome = "unknown-source"
        elif not quote or quote not in context[source_id]["content"]:
            outcome = "quote-mismatch"
        elif any(source_id == key and quote == text for key, _, text in fields.get(field, [])):
            outcome = "verified"
            verified.add((field, source_id, quote))
        else:
            outcome = "unsupported-field"
        expected_checks.append({"claim": claim, "outcome": outcome})

    result = case["result"]
    assert result["status"] == expected_status and result["checks"] == expected_checks
    assert [field["field"] for field in result["fields"]] == list(fields)
    for field in result["fields"]:
        name = field["field"]
        facts = fields[name]
        assert field["status"] == {0: "missing", 1: "supported", 2: "conflict"}[len(facts)]
        assert len(field["lines"]) == len(facts)
        for line, (key, value, quote) in zip(field["lines"], facts):
            source = context[key]
            assert quote in source["content"].splitlines()
            assert line["citation"] == {
                "field": name, "sourceId": key, "value": value, "quote": quote,
                "title": source["title"], "url": source["url"],
            }
            expected_origin = "model-quote" if (name, key, quote) in verified else "source-fallback"
            assert line["origin"] == expected_origin
    print(f"{case['id']}: {expected_status}, {sum(len(facts) for facts in fields.values())} verified source lines")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/generation-smoke.json"))
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    with urlopen(base + "/api/generation-lab", timeout=600) as response:
        report = json.load(response)
    assert report["model"] == "qwen2.5:1.5b" and report["maxTokens"] == 512
    assert report["plainPrompt"] != report["structuredPrompt"]
    assert [case["id"] for case in report["cases"]] == list(FIXTURES)
    earlier = json.loads((ROOT / "docs/08-reranking-context/evidence/live-smoke.json").read_text(encoding="utf-8"))
    baseline = {source["id"]: source for source in earlier["passages"]}
    baseline["generation-conflict:1"] = {
        "id": "generation-conflict:1", "format": "HTML", "title": "办理核销的时间",
        "content": CONFLICT_LINE, "url": "/samples/generation-conflict.html#settlement-date",
    }
    for case in report["cases"]:
        verify_case(base, case, baseline)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
