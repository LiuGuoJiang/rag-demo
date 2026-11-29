"""Verify the isolated lesson 11 index with real embeddings and separate HTTP sessions."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import json
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

ROOT = "/api/maintenance-lab"
DEADLINE = "出差结束后几个工作日内提交差旅预支款核销材料？"
REVIEW = "财务复核差旅预支款核销时，台账的复核标记是什么？"
MARKER = "FNC-231"
TRAVEL = ROOT + "/source/travel-faq/"


def request(base, session, path, body=None, expected=200, post=False):
    data = json.dumps(body, ensure_ascii=False).encode() if body is not None else (b"" if post else None)
    req = Request(base + path, data=data, headers={"Content-Type": "application/json"})
    try:
        with session.open(req, timeout=90) as response:
            assert response.status == expected, (path, response.status)
            if path.startswith(ROOT):
                assert response.headers.get("Cache-Control") == "no-store", path
            text = response.read().decode("utf-8")
            if response.headers.get_content_type() == "application/json":
                return json.loads(text)
            return text
    except HTTPError as error:
        text = error.read().decode("utf-8")
        assert error.code == expected and MARKER not in text, (path, error.code, text)
        assert error.headers.get("Cache-Control") == "no-store", path
        return error.code


def typed_session():
    return build_opener(HTTPCookieProcessor(CookieJar()))


def verify(base):
    session, other = typed_session(), typed_session()
    baseline = request(base, session, "/api/library")

    def call(path, **kwargs):
        return request(base, session, ROOT + path, **kwargs)

    def ask(question, scoped=True, path="/search"):
        return call(path, body={"question": question, "onlyTravel": scoped})

    def source(key, revision, expected=200):
        return call("/source/travel-faq/" + key + "?revision=" + str(revision), expected=expected)

    def check_hits(hits, revision, may_read_finance):
        assert len(hits) <= 3
        for hit in hits:
            result = hit["source"]
            chunk = result["chunk"]
            assert chunk["documentId"] == "travel-faq" and result["revision"] == revision
            assert chunk["audience"] == "PUBLIC" or may_read_finance
            assert result["url"] == TRAVEL + chunk["key"] + "?revision=" + str(revision)
            text = request(base, session, result["url"])
            assert text == chunk["title"] + "\n\n" + chunk["content"]

    no_session = source("settlement-date", 1, 401)
    assert call("/start", post=True) == "EMPLOYEE"
    employee_v1 = ask(DEADLINE)
    assert len(employee_v1) == 3 and "五个工作日" in employee_v1[0]["source"]["chunk"]["content"]
    check_hits(employee_v1, 1, False)
    employee_review = ask(REVIEW, path="/search?persona=FINANCE")
    check_hits(employee_review, 1, False)
    assert len(employee_review) == 3 and MARKER not in json.dumps(employee_review, ensure_ascii=False)
    denied_restricted = source("finance-review", 1, 404)
    employee_publish = call("/revision/2", post=True, expected=403)
    assert call("/persona/FINANCE", post=True) == "FINANCE"
    finance_v1 = ask(REVIEW)
    check_hits(finance_v1, 1, True)
    assert MARKER in finance_v1[0]["source"]["chunk"]["content"]
    finance_source = source("finance-review", 1)
    assert MARKER in finance_source
    finance_publish = call("/revision/2", post=True, expected=403)
    assert request(base, other, ROOT + "/start", post=True) == "EMPLOYEE"

    assert call("/persona/MAINTAINER", post=True) == "MAINTAINER"
    assert call("/revision/3", post=True, expected=409) == 409
    with ThreadPoolExecutor(max_workers=2) as pool:
        race = list(pool.map(lambda _: call("/revision/2", post=True), range(2)))
    race.sort(key=lambda change: change["alreadyApplied"])
    assert race == [
        {"revision": 2, "embedded": 1, "removed": 1, "reused": 2, "alreadyApplied": False},
        {"revision": 2, "embedded": 0, "removed": 0, "reused": 0, "alreadyApplied": True},
    ]

    assert call("/persona/EMPLOYEE", post=True) == "EMPLOYEE"
    employee_v2 = ask(DEADLINE)
    check_hits(employee_v2, 2, False)
    assert len(employee_v2) == 2 and "三个工作日" in employee_v2[0]["source"]["chunk"]["content"]
    employee_review_v2 = ask(REVIEW)
    check_hits(employee_review_v2, 2, False)
    assert "五个工作日" not in json.dumps(employee_v2, ensure_ascii=False)
    assert "legacy-form" not in json.dumps(employee_v2) and MARKER not in json.dumps(employee_review_v2)
    stale_deadline = source("settlement-date", 1, 404)
    removed_legacy = source("legacy-form", 1, 404)
    employee_restricted_v2 = source("finance-review", 2, 404)
    assert "五个工作日" in request(base, other, TRAVEL + "settlement-date?revision=1")
    assert call("/persona/FINANCE", post=True) == "FINANCE"
    finance_v2 = ask(REVIEW)
    check_hits(finance_v2, 2, True)
    assert len(finance_v2) == 3 and MARKER in finance_v2[0]["source"]["chunk"]["content"]
    assert source("finance-review", 2) == finance_source

    assert call("/persona/MAINTAINER", post=True) == "MAINTAINER"
    withdrawal = call("/revision/3", post=True)
    assert withdrawal == {"revision": 3, "embedded": 0, "removed": 3, "reused": 0, "alreadyApplied": False}
    assert call("/revision/2", post=True, expected=409) == 409
    assert call("/persona/EMPLOYEE", post=True) == "EMPLOYEE"
    withdrawn = ask(DEADLINE)
    assert withdrawn == []
    withdrawn_source = source("settlement-date", 2, 404)
    assert call("/persona/FINANCE", post=True) == "FINANCE"
    assert ask(REVIEW) == []
    withdrawn_finance = source("finance-review", 2, 404)
    other_hit = ask("报销单退回后怎么重新提交？", scoped=False)
    assert other_hit and all(hit["source"]["chunk"]["documentId"] != "travel-faq" for hit in other_hit)
    assert "重新提交沿用原报销单编号" in call("/source/expense-handbook/page-2?revision=1")
    assert request(base, session, "/api/library") == baseline
    return {
        "questions": {"deadline": DEADLINE, "financeReview": REVIEW},
        "revision1": {"employeeDeadline": employee_v1, "employeeReview": employee_review, "financeReview": finance_v1},
        "revision2": {"employeeDeadline": employee_v2, "employeeReview": employee_review_v2, "financeReview": finance_v2},
        "concurrentPublish": race,
        "withdrawal": {"publication": withdrawal, "scopedHits": withdrawn, "remainingCorpusHits": other_hit},
        "httpChecks": {
            "beforeStarting": no_session, "employeeRestrictedV1": denied_restricted,
            "employeePublish": employee_publish, "financePublish": finance_publish,
            "staleDeadlineAfterUpdate": stale_deadline, "removedLegacyTemplate": removed_legacy,
            "employeeRestrictedV2": employee_restricted_v2, "deadlineAfterWithdrawal": withdrawn_source,
            "financeSourceAfterWithdrawal": withdrawn_finance,
        },
        "separateSessionStayedAtRevision1": True,
        "legacyLibraryUnchanged": True,
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:18474")
    parser.add_argument("--output", type=Path, default=Path("artifacts/maintenance-smoke.json"))
    args = parser.parse_args()
    report = verify(args.base_url.rstrip("/"))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
