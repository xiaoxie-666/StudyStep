"""Run the StudyStep course-to-grade flow against a running local stack."""

import argparse
import concurrent.futures
import json
import time
import urllib.error
import urllib.request
from urllib.parse import urlsplit
from datetime import datetime, timedelta, timezone
from uuid import uuid4


DEMO_COURSES = {1: "Java 后端基础", 2: "缓存与数据一致性"}


def execute(base, admin_user, admin_password, course_id):
    entrypoint = urlsplit(base)
    origin = f"{entrypoint.scheme}://{entrypoint.netloc}"

    def request(method, path, data=None, token=None, expected=(200,)):
        body = None if data is None else json.dumps(data).encode("utf-8")
        headers = {"Content-Type": "application/json"}
        if method in {"POST", "PUT", "DELETE"}:
            headers["Origin"] = origin
        if token:
            headers["Authorization"] = f"Bearer {token}"
        req = urllib.request.Request(base + path, data=body, headers=headers, method=method)
        try:
            reply = urllib.request.urlopen(req, timeout=15)
        except urllib.error.HTTPError as err:
            reply = err
        with reply:
            raw = reply.read()
            status = reply.getcode()
        if status not in expected:
            raise AssertionError(f"{method} {path}: HTTP {status}, {raw.decode(errors='replace')}")
        payload = json.loads(raw) if raw else {}
        if status < 400 and payload.get("code") != 0:
            raise AssertionError(f"{method} {path}: {payload}")
        return status, payload.get("data")

    def login(name, password):
        return request("POST", "/auth/login", {"username": name, "password": password})[1]["token"]

    def poll(label, callback, timeout=90):
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            result = callback()
            if result:
                return result
            time.sleep(0.6)
        raise AssertionError(f"Timed out waiting for {label}")

    admin = login(admin_user, admin_password)
    password = "Smoke@2026"
    unique = uuid4().hex[:10]
    students = []
    for suffix in ("a", "b"):
        name = f"smoke{unique}{suffix}"
        request("POST", "/admin/users", {
            "username": name, "password": password, "displayName": name, "role": "STUDENT"
        }, admin)
        students.append(login(name, password))
    learner, other = students
    _, exams = request("GET", "/exams", token=admin)
    exam = next(exam for exam in exams if exam["courseId"] == course_id and exam["status"] == "PUBLISHED")
    course_path = f"/courses/{course_id}"
    course_exams = f"/candidate/courses/{course_id}/exams"
    _, course = request("GET", course_path, token=learner)
    assert course["course"]["title"] == DEMO_COURSES[course_id], course["course"]
    assert course["unlocked"] is False and course["lesson"] is None
    request("GET", course_exams, token=learner, expected=(403,))
    request("POST", f"/candidate/exams/{exam['id']}/start", token=learner, expected=(403,))
    now = datetime.now(timezone(timedelta(hours=8))).replace(tzinfo=None, microsecond=0)
    _, activity = request("POST", "/admin/learning/activities", {
        "courseId": course_id, "title": f"Smoke 课程验收 {unique}", "stock": 1,
        "startsAt": (now - timedelta(minutes=1)).isoformat(),
        "endsAt": (now + timedelta(hours=1)).isoformat(),
        "redeemBy": (now + timedelta(days=1)).isoformat(),
    }, admin)
    assert activity["title"] == f"Smoke 课程验收 {unique}", activity
    path = f"/coupon-activities/{activity['id']}"
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        outcomes = list(pool.map(lambda _: request("POST", path + "/claims", token=learner,
                                                  expected=(200, 202, 429)), range(4)))
    claims = {claim["id"] for _, claim in outcomes if claim}
    assert len(claims) == 1, outcomes
    request("POST", path + "/claims", token=other, expected=(409,))

    def arrived():
        _, claim = request("GET", path + "/my-claim", token=learner)
        return claim and claim["status"] == "ISSUED"

    poll("coupon issuance", arrived)
    assert request("GET", course_path, token=learner)[1]["lesson"] is None
    request("GET", course_exams, token=learner, expected=(403,))
    _, coupons = request("GET", "/my-coupons", token=learner)
    assert len(coupons) == 1, coupons
    redeem = f"/my-coupons/{coupons[0]['id']}/redeem"
    request("POST", redeem, token=other, expected=(404,))
    assert request("POST", redeem, token=learner)[1]["unlocked"]
    assert request("POST", redeem, token=learner)[1]["unlocked"]
    assert "## " in request("GET", course_path, token=learner)[1]["lesson"]
    assert any(row["id"] == exam["id"] for row in request("GET", course_exams, token=learner)[1])
    assert request("GET", course_path, token=other)[1]["lesson"] is None
    other_course = 2 if course_id == 1 else 1
    assert request("GET", f"/courses/{other_course}", token=learner)[1]["lesson"] is None
    request("GET", f"/candidate/courses/{other_course}/exams", token=learner, expected=(403,))

    start = f"/candidate/exams/{exam['id']}/start"
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        attempts = list(pool.map(lambda _: request("POST", start, token=learner)[1], range(4)))
    assert len({attempt["attemptId"] for attempt in attempts}) == 1
    attempt = attempts[0]
    attempt_path = f"/candidate/attempts/{attempt['attemptId']}"
    for question in attempt["questions"]:
        answer = question["options"][0].split(".")[0] if question["options"] else "properties"
        _, saved = request("PUT", attempt_path + "/answers", {
            "questionId": question["questionId"], "answer": answer, "version": question["version"]
        }, learner)
        assert saved["version"] == question["version"] + 1

    request("POST", attempt_path + "/submit", token=learner)
    request("POST", attempt_path + "/submit", token=learner)

    def grade():
        _, grades = request("GET", "/candidate/results", token=learner)
        return next((row for row in grades if row["attemptId"] == attempt["attemptId"]), None)

    result = poll("final grade", grade)
    assert result["status"] == "COMPLETED", result
    _, activities = request("GET", "/admin/learning/activities", token=admin)
    stats = next(row for row in activities if row["id"] == activity["id"])
    assert (stats["stockLeft"], stats["pending"], stats["issued"]) == (0, 0, 1), stats
    request("PUT", f"/admin/learning/activities/{activity['id']}/close", token=admin)
    print(f"PASS course={course_id} activity={activity['id']} attempt={attempt['attemptId']} grade={result['totalScore']}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--base", default="http://127.0.0.1:8080/api")
    cli.add_argument("--admin-user", default="admin")
    cli.add_argument("--admin-password", default="Admin@123")
    cli.add_argument("--course", type=int, choices=DEMO_COURSES, default=1)
    args = cli.parse_args()
    execute(args.base.rstrip("/"), args.admin_user, args.admin_password, args.course)
