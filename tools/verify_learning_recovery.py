"""Kafka 离线、重复投递、Flink checkpoint 恢复的真实联调。"""
import json
import subprocess
import time
from pathlib import Path
import requests
from verify_learning import Student, SUBJECT, LEAF, BASE
import argparse

JM = "kaoyan-learning-jobmanager-1"
KAFKA = "kaoyan-learning-kafka-1"

def docker(*args, input=None):
    result = subprocess.run(["docker", *args], input=input, text=True, encoding="utf-8", capture_output=True, timeout=45)
    assert result.returncode == 0, result.stdout + result.stderr
    return result.stdout

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--password", required=True)
    args = parser.parse_args()
    student = Student("student@example.test", args.password)
    observations = []
    session = student.session(LEAF, "medium")
    question = next(q for q in session["questions"] if q["versionId"].endswith("000007"))
    docker("stop", KAFKA)
    try:
        attempt, started = student.answer(session, question, "D")
        status = student.call("GET", f"/practice/recommendations/status?attemptId={attempt['id']}")
        assert status["pending"]
        observations.append({"scenario": "kafka-offline-submit-saved", "attemptId": attempt["id"], "pending": True})
    finally:
        docker("start", KAFKA)
    group = student.recommendation(attempt)
    observations.append({"scenario": "kafka-recovered", "result": group,
        "elapsedMs": round((time.monotonic()-started)*1000)})
    event = {"eventId": "duplicate-verification", "eventType": "answer_submit", "userId": "10000000-0000-4000-8000-000000000001",
        "itemId": question["versionId"], "questionId": question["id"], "attemptId": attempt["id"],
        "subjectId": SUBJECT, "knowledgeId": LEAF, "kind": question["kind"], "difficulty": "medium",
        "correct": attempt["correct"], "timestamp": attempt["submittedAt"], "independent": False}
    payload = event["userId"] + "\t" + json.dumps(event) + "\n"
    docker("exec", "-i", KAFKA, "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server", "kafka:9092",
        "--topic", "learning-behavior", "--property", "parse.key=true", input=payload * 2)
    time.sleep(2)
    after = student.recommendation(attempt)
    assert group["stats"]["totalAttempts"] == after["stats"]["totalAttempts"]
    observations.append({"scenario": "duplicate-delivery", "totalBefore": group["stats"]["totalAttempts"],
        "totalAfter": after["stats"]["totalAttempts"]})
    jobs = requests.get("http://127.0.0.1:18081/jobs/overview").json()["jobs"]
    job = next(j for j in jobs if j["state"] == "RUNNING")
    checkpoint = requests.get(f"http://127.0.0.1:18081/jobs/{job['jid']}/checkpoints").json()["latest"]["completed"]
    path = checkpoint["external_path"]
    assert path.startswith("file:/opt/flink/state/checkpoints/")
    docker("exec", JM, "flink", "cancel", job["jid"])
    session = student.session(LEAF, "easy")
    question = session["questions"][0]
    attempt, started = student.answer(session, question, "A")
    time.sleep(2)
    status = student.call("GET", f"/practice/recommendations/status?attemptId={attempt['id']}")
    assert status["pending"]
    result = docker("exec", JM, "flink", "run", "-d", "-s", path, "-c",
        "com.kaoyan.ai.flink.LearningRecommendationJob", "/jobs/learning-recommendation-job.jar",
        "--bootstrap", "kafka:9092", "--checkpoint", "file:///opt/flink/state/checkpoints", "--parallelism", "2")
    group = student.recommendation(attempt)
    observations.append({"scenario": "checkpoint-recovery", "checkpoint": path, "submission": result,
        "attemptId": attempt["id"], "pendingWhileStopped": True, "result": group,
        "elapsedMs": round((time.monotonic()-started)*1000)})
    Path(".local-data/learning-recovery-verification.json").write_text(json.dumps(observations, ensure_ascii=False, indent=2), encoding="utf-8")
    print("PASS", len(observations), "recovery observations")

if __name__ == "__main__": main()
