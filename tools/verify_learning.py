"""对正在运行的本地开发服务执行真实推荐验收，不修改既有作答或错题。"""
import argparse
import json
import time
import uuid
from pathlib import Path
import requests

BASE = "http://127.0.0.1:8080/api/v1"
SUBJECT = "30000000-0000-4000-8000-000000000003"
LEAF = "92000000-0000-4000-8000-000000000001"
OTHER = "92000000-0000-4000-8000-000000000002"

class Student:
    def __init__(self, email, password):
        self.http = requests.Session()
        self.csrf()
        self.call("POST", "/auth/login", {"email": email, "password": password})
        self.csrf()

    def csrf(self):
        self.http.headers["X-CSRF-Token"] = self.http.get(BASE + "/session/csrf").json()["data"]["token"]

    def call(self, method, path, body=None, key=None):
        response = self.http.request(method, BASE + path, json=body,
            headers={"Idempotency-Key": key or str(uuid.uuid4())}, timeout=20)
        assert response.ok, (response.status_code, response.text)
        return response.json()["data"]

    def session(self, leaf, difficulty):
        return self.call("POST", "/practice/sessions", {"type": "special", "subjectId": SUBJECT,
            "knowledgeId": leaf, "difficulty": difficulty})

    def answer(self, session, question, option):
        aid = str(uuid.uuid4())
        body = {"questionVersionId": question["versionId"], "answer": {"kind": "singleChoice", "optionId": option},
            "requestId": aid, "attemptId": aid, "durationMs": 1000}
        started = time.monotonic()
        result = self.call("POST", f"/practice/sessions/{session['id']}/attempts", body, aid)
        repeat = self.call("POST", f"/practice/sessions/{session['id']}/attempts", body, aid)
        assert result["id"] == repeat["id"]
        return result, started

    def recommendation(self, attempt=None, leaf=LEAF):
        suffix = f"?subjectId={SUBJECT}&knowledgeId={leaf}"
        if attempt:
            suffix += "&attemptId=" + attempt["id"]
        for _ in range(40):
            result = self.call("GET", "/practice/recommendations" + suffix)
            if not result.get("pending"):
                return result
            time.sleep(0.5)
        raise AssertionError("Flink 未在 20 秒内更新推荐")

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--password", required=True)
    parser.add_argument("--email-a", default="student@example.test")
    parser.add_argument("--email-b", default="student2@example.test")
    args = parser.parse_args()
    a, b = Student(args.email_a, args.password), Student(args.email_b, args.password)
    observations = []
    session = a.session(LEAF, "medium")
    q = next(q for q in session["questions"] if q["versionId"].endswith("000002"))
    attempt, started = a.answer(session, q, "B")
    assert not attempt["correct"]
    group = a.recommendation(attempt)
    assert group["targetDifficulty"] == "easy"
    assert all(x["knowledgeId"] == LEAF and x["difficulty"] == "easy" and x["kind"] == q["kind"]
        and x["versionId"] != q["versionId"] for x in group["items"] if not x["related"])
    observations.append({"scenario": "wrong-medium-to-basic", "attemptId": attempt["id"],
        "recommendationId": group["recommendationId"], "elapsedMs": round((time.monotonic()-started)*1000),
        "result": group})
    batch_id = group["recommendationId"]
    for event in ["exposure", "click"]:
        a.call("POST", f"/practice/recommendations/{batch_id}/events", {"eventType": event})
    practice = a.call("POST", f"/practice/recommendations/{batch_id}/start")
    answers = {"1": "A", "4": "A", "5": "D", "6": "A"}
    for question in practice["questions"]:
        if question["knowledgeId"] != LEAF: continue
        option = answers[str(int(question["versionId"][-3:]))]
        attempt, started = a.answer(practice, question, option)
        assert attempt["correct"]
        group = a.recommendation(attempt)
        observations.append({"scenario": "independent-basic-answer", "attemptId": attempt["id"],
            "elapsedMs": round((time.monotonic()-started)*1000), "result": group})
    assert group["level"] == 2, "账号已有作答会影响独立性，请使用新的开发验收账号"
    assert group["targetDifficulty"] == "medium"
    other_session = b.session(OTHER, "medium")
    question = next(q for q in other_session["questions"] if q["versionId"].endswith("000008"))
    other_attempt, started = b.answer(other_session, question, "A")
    other_group = b.recommendation(other_attempt, OTHER)
    assert other_group["knowledgeId"] == OTHER
    assert a.recommendation(attempt)["level"] == 2
    observations.append({"scenario": "student-isolation", "result": other_group})
    output = Path(".local-data/learning-verification.json")
    output.write_text(json.dumps(observations, ensure_ascii=False, indent=2), encoding="utf-8")
    print("PASS", len(observations), "observations", output)

if __name__ == "__main__": main()
