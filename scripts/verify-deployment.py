"""Record one phase of the isolated Compose troubleshooting lab (Python 3.9+)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID

QUESTION = "报销单被退回后怎么重新提交？"
CHAT_MODEL = "qwen2.5:1.5b"
MISSING_MODEL = "lesson12-chat-model-missing"
SOURCE = "expense-handbook:2"


def request(base, path, body=None, post=False):
    data = json.dumps(body, ensure_ascii=False).encode() if body is not None else (b"" if post else None)
    call = Request(base + path, data=data, headers={"Content-Type": "application/json"})
    try:
        with urlopen(call, timeout=150) as reply:
            return reply.status, reply.headers, json.load(reply)
    except HTTPError as error:
        with error:
            return error.code, error.headers, json.load(error)


def compose(project, *command):
    return subprocess.check_output(["docker", "compose", "-p", project, *command], text=True, timeout=45)


def logs(project, service):
    return compose(project, "logs", "--no-color", "--no-log-prefix", service).splitlines()


def record(base, project, phase, output_dir):
    status, _, before = request(base, "/api/library")
    assert status == 200
    if phase == "initial":
        assert before == [], "Choose a fresh Compose project for the initial phase"
        status, _, sections = request(base, "/api/library", post=True)
        assert status == 200
    else:
        sections = before
    assert len(sections) == 7
    formats = {section["format"] for section in sections}
    assert formats == {"PDF", "Markdown", "HTML"}
    library_digest = hashlib.sha256(json.dumps(sections, sort_keys=True, ensure_ascii=False).encode()).hexdigest()

    service_logs = logs(project, "ollama")
    path = "/api/library/ask"
    status, headers, response = request(base, path, {"question": QUESTION})
    request_id = headers["X-Request-ID"]
    assert UUID(request_id).version == 4
    lines = [line for line in logs(project, "app") if f"request_id={request_id} " in line]
    assert len(lines) == 2
    retrieval = f"stage=retrieval outcome=ok candidates=2 first_source={SOURCE} "
    assert retrieval in lines[0] and QUESTION not in "\n".join(lines)

    updated = logs(project, "ollama")
    assert updated[:len(service_logs)] == service_logs
    upstream = [line for line in updated[len(service_logs):] if 'POST     "/api/chat"' in line]
    expected_status = 404 if phase == "fault" else 200
    assert len(upstream) == 1 and re.search(rf"\|\s*{expected_status}\s*\|", upstream[0]), upstream

    if phase == "fault":
        assert status == response["status"] == 502
        assert f"stage=generation outcome=error model={MISSING_MODEL} " in lines[1]
        assert "answer" not in response and MISSING_MODEL not in json.dumps(response)
    else:
        assert status == 200
        assert f"stage=generation outcome=ok model={CHAT_MODEL} " in lines[1]
        assert response["source"]["sourceUrl"] == "/expense-handbook.pdf#page=2"
        assert response["source"] == response["hits"][0]["section"]
        assert all(word in response["answer"] for word in ("原单", "重新提交", "编号"))

    models = compose(project, "exec", "-T", "ollama", "ollama", "list")
    assert CHAT_MODEL in models and "qwen3-embedding:0.6b" in models and MISSING_MODEL not in models
    if phase != "initial":
        initial = json.loads((output_dir / "initial.json").read_text(encoding="utf-8"))
        assert initial["librarySha256"] == library_digest
        if phase == "recovered":
            fault = json.loads((output_dir / "fault.json").read_text(encoding="utf-8"))
            assert fault["librarySha256"] == library_digest and fault["httpStatus"] == 502
            assert [hit["section"] for hit in initial["response"]["hits"]] == [
                hit["section"] for hit in response["hits"]
            ]
            assert len({initial["requestId"], fault["requestId"], request_id}) == 3

    report = {
        "project": project, "phase": phase, "question": QUESTION, "requestId": request_id,
        "httpStatus": status, "sectionCountBefore": len(before), "sectionCountAfter": len(sections),
        "librarySha256": library_digest, "response": response,
        "applicationLog": lines, "ollamaLog": upstream,
        "installedModels": [line.split()[0] for line in models.splitlines()[1:] if line.strip()],
    }
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("phase", choices=("initial", "fault", "recovered"))
    parser.add_argument("--project", default=os.getenv("COMPOSE_PROJECT_NAME", "rag-demo-lesson12"))
    parser.add_argument("--base-url", default="http://127.0.0.1:18475")
    parser.add_argument("--output-dir", type=Path, default=Path("artifacts/deployment"))
    args = parser.parse_args()
    report = record(args.base_url.rstrip("/"), args.project, args.phase, args.output_dir)
    args.output_dir.mkdir(parents=True, exist_ok=True)
    output = args.output_dir / (args.phase + ".json")
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"HTTP {report['httpStatus']} · {report['requestId']} · {output}")


if __name__ == "__main__":
    main()
