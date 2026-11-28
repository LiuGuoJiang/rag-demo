"""Check all three corpus files with the running demo and keep the actual responses."""
import argparse
from collections import Counter
from html.parser import HTMLParser
import json
from pathlib import Path
from urllib.parse import urldefrag
from urllib.request import Request, urlopen

CASES = (
    (
        "报销单被退回后怎么重新提交？",
        "PDF",
        "/expense-handbook.pdf#page=2",
        ("原单", "重新提交", "单编号"),
    ),
    (
        "只有电子发票，缺少付款凭证怎么办？",
        "Markdown",
        "/sources/receipt-policy#section-1",
        ("截图", "付款日期", "金额", "收款方"),
    ),
    (
        "多余的差旅预支款要转到哪里，附言写什么，转账回单上传到哪里？",
        "HTML",
        "/samples/travel-faq.html#return-balance",
        ("公司财务账户", "预支单编号", "回单"),
    ),
)


class HeadingAnchors(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = set()

    def handle_starttag(self, tag, attrs):
        anchor = dict(attrs).get("id")
        if tag == "h2" and anchor:
            self.ids.add(anchor)


def verify(base):
    def request(path, method="GET", payload=None):
        body = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
        req = Request(base + path, data=body, headers={"Content-Type": "application/json"}, method=method)
        with urlopen(req, timeout=240) as response:
            return json.load(response)

    before = request("/api/library")
    indexed = request("/api/library", "POST")
    formats = Counter(section["format"] for section in indexed)
    assert formats == {"PDF": 3, "Markdown": 2, "HTML": 2}, formats
    assert len({(section["documentId"], section["sectionNumber"]) for section in indexed}) == 7
    assert request("/api/library", "POST") == indexed == request("/api/library")
    assert "站点导航页脚" not in "".join(section["content"] for section in indexed)

    results = []
    for question, expected_format, expected_url, required_phrases in CASES:
        answer = request("/api/library/ask", "POST", {"question": question})
        first_hit = answer["hits"][0]["section"]
        assert answer["source"] == first_hit, answer
        assert first_hit["format"] == expected_format and first_hit["sourceUrl"] == expected_url, answer
        assert all(phrase in answer["answer"] for phrase in required_phrases), answer
        source_path, fragment = urldefrag(expected_url)
        with urlopen(base + source_path, timeout=20) as response:
            mime = response.headers.get_content_type()
            if expected_format == "PDF":
                assert mime == "application/pdf" and response.read(5) == b"%PDF-"
            else:
                assert mime == "text/html"
                headings = HeadingAnchors()
                headings.feed(response.read().decode("utf-8"))
                assert fragment in headings.ids
            results.append({"question": question, "response": answer, "sourceHttpStatus": response.status})

    return {"initialSections": len(before), "formatCounts": formats, "indexedSections": indexed,
            "repeatImportKeptSameSections": True, "cases": results}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/library-smoke.json"))
    args = parser.parse_args()
    evidence = verify(args.base_url.rstrip("/"))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
