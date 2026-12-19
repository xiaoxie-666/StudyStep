"""Run JMeter against a fresh StudyStep course and verify the same users in both databases."""
import argparse
import csv
import json
import math
import os
from pathlib import Path
import subprocess
import time
from datetime import datetime, timedelta, timezone
from urllib.request import Request, urlopen

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parent


def api(port, path, method="GET", token=None, body=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = Request(f"http://127.0.0.1:{port}/api{path}",
                      headers=headers, method=method,
                      data=None if body is None else json.dumps(body).encode())
    with urlopen(request, timeout=20) as response:
        result = json.load(response)
    if result["code"] != 0:
        raise RuntimeError(result["message"])
    return result["data"]


def create_fixture(args):
    password = os.getenv("STUDYSTEP_ADMIN_PASSWORD", "Admin@123")
    admin = api(args.port, "/auth/login", "POST", body={"username": "admin", "password": password})["token"]
    for number in (args.account_start, args.account_start + args.threads - 1):
        api(args.port, "/auth/login", "POST",
            body={"username": f"loadtest{number:04d}", "password": args.student_password})
    stamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    now = datetime.now(timezone(timedelta(hours=8))).replace(tzinfo=None, microsecond=0)
    starts = (now - timedelta(minutes=2)).isoformat()
    ends = (now + timedelta(hours=2)).isoformat()
    course = api(args.port, "/admin/learning/courses", "POST", admin, {
        "title": f"JMeter E2E {stamp}", "category": "Performance validation",
        "summary": "Dedicated fixture for course coupon to grade testing.",
        "lesson": "STUDYSTEP_LOAD_MATERIAL\nProtected notes for the enrolled test cohort.",
    })
    question_bank = api(args.port, "/questions?page=1&size=50", token=admin)["records"]
    ids = [question["id"] for question in question_bank if question["type"] in {"SINGLE", "JUDGE"}][:args.questions]
    if len(ids) != args.questions:
        raise RuntimeError("Insufficient objective questions in the question bank.")
    exam = api(args.port, "/exams", "POST", admin, {
        "title": f"JMeter E2E exam {stamp}", "courseId": course["id"],
        "startTime": starts, "endTime": ends, "durationMinutes": 60, "questionIds": ids,
    })
    api(args.port, f"/exams/{exam['id']}/publish", "PUT", admin)
    activity = api(args.port, "/admin/learning/activities", "POST", admin, {
        "courseId": course["id"], "title": f"JMeter E2E coupon {stamp}", "stock": args.threads,
        "startsAt": starts, "endsAt": ends, "redeemBy": (now + timedelta(days=1)).isoformat(),
    })
    return stamp, course["id"], exam["id"], activity["id"], admin


def verify_database(sql):
    command = ["docker", "compose", "exec", "-T", "mysql", "sh", "-ec",
               'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot --batch --raw']
    result = subprocess.run(command, cwd=PROJECT, input=sql, text=True, encoding="utf-8",
                            capture_output=True, check=True, timeout=30)
    rows = list(csv.DictReader(result.stdout.splitlines(), delimiter="\t"))
    if len(rows) != 1:
        raise RuntimeError(f"Expected one MySQL verification row, got {len(rows)}.")
    return {key: int(value) for key, value in rows[0].items()}


def p99(values):
    values = sorted(values)
    return values[math.ceil(len(values) * .99) - 1]


def http_summary(jtl):
    uses = {}
    with jtl.open(newline="", encoding="utf-8") as source:
        samples = list(csv.DictReader(source))
    if not samples:
        raise RuntimeError("JMeter produced no HTTP samples.")
    for row in samples:
        uses.setdefault(row["label"], []).append(row)

    def summarize(items):
        durations = [int(row["elapsed"]) for row in items]
        starts = [int(row["timeStamp"]) for row in items]
        seconds = (max(start + elapsed for start, elapsed in zip(starts, durations)) - min(starts)) / 1000
        return {
            "samples": len(items), "errors": sum(row["success"] != "true" for row in items),
            "p99_ms": p99(durations), "requests_per_second": round(len(items) / max(seconds, .001), 2),
        }

    return summarize(samples), {label: summarize(items) for label, items in sorted(uses.items())}


def run(args):
    stamp, course, exam, activity, admin = create_fixture(args)
    folder = HERE / "results" / f"course-e2e-{args.threads}users-{stamp}"
    folder.mkdir(parents=True)
    jar = args.jmeter_home / "bin" / "ApacheJMeter.jar"
    jtl = folder / "requests.jtl"
    account_file = folder / "users.csv"
    template = (HERE / "course-e2e-check.sql").read_text(encoding="utf-8")
    end = args.account_start + args.threads - 1
    sql = (template.replace("@ACTIVITY@", str(activity)).replace("@COURSE@", str(course))
           .replace("@EXAM@", str(exam)).replace("@START@", str(args.account_start)).replace("@END@", str(end))
           .replace("@QUESTIONS@", str(args.questions)))
    (folder / "verification.sql").write_text(sql, encoding="utf-8")
    metadata = {"course": course, "exam": exam, "activity": activity, "threads": args.threads,
                "ramp_seconds": args.ramp, "port": args.port, "questions": args.questions,
                "account_start": args.account_start, "account_end": end}
    (folder / "run-info.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    print(f"E2E fixture {metadata}; evidence {folder}", flush=True)
    command = ["java", "-Xms256m", "-Xmx1536m", "-Xss512k", "-jar", str(jar), "-n",
               "-t", str(HERE / "course-e2e.jmx"), "-l", str(jtl), "-j", str(folder / "jmeter.log"),
               "-e", "-o", str(folder / "report"), f"-Jthreads={args.threads}", f"-Jramp={args.ramp}",
               f"-Jport={args.port}", f"-Jusers={account_file}", f"-Jcourse={course}",
               f"-Jexam={exam}", f"-Jactivity={activity}", f"-Jquestions={args.questions}",
               "-Jjmeter.save.saveservice.output_format=csv"]
    with account_file.open("w", newline="", encoding="utf-8") as file:
        csv.writer(file).writerows((f"loadtest{number:04d}", args.student_password)
                                   for number in range(args.account_start, end + 1))
    try:
        process = subprocess.run(command, cwd=PROJECT, timeout=args.ramp + 500)
    finally:
        account_file.unlink(missing_ok=True)
    overall, http = http_summary(jtl)
    counts = verify_database(sql)
    required = {
        "cohort": args.threads, "stock_total": args.threads, "stock_left": 0, "claim_total": args.threads,
        "issued": args.threads, "coupons": args.threads, "redeemed": args.threads,
        "entitled": args.threads, "coupon_outbox_sent": args.threads, "submitted": args.threads,
        "attempts": args.threads, "answers": args.threads * args.questions, "complete_papers": args.threads,
        "graded": args.threads, "grade_outbox_sent": args.threads,
    }
    http_valid = len(http) == 11 and all(
        metric["errors"] == 0 and (
            metric["samples"] >= args.threads if label.startswith(("04", "11"))
            else metric["samples"] == args.threads * (args.questions if label.startswith("09") else 1)
        )
        for label, metric in http.items()
    )
    passed = process.returncode == 0 and http_valid and all(counts.get(key) == value for key, value in required.items())
    result = {"passed": passed, "jmeter_exit_code": process.returncode,
              "total_http_samples": overall["samples"], "unexpected_errors": overall["errors"],
              "database": counts, "http_overall": overall, "http": http}
    (folder / "acceptance.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, indent=2), flush=True)
    if not passed:
        raise SystemExit("StudyStep course E2E did not pass. See JTL, JMeter log, and acceptance.json.")
    api(args.port, f"/admin/learning/activities/{activity}/close", "PUT", admin)
    api(args.port, f"/exams/{exam}/close", "PUT", admin)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--jmeter-home", type=Path, required=True)
    cli.add_argument("--threads", type=int, default=20)
    cli.add_argument("--ramp", type=int, default=15)
    cli.add_argument("--port", type=int, default=8080)
    cli.add_argument("--questions", type=int, default=4)
    cli.add_argument("--account-start", type=int, default=1001)
    cli.add_argument("--student-password", default=os.getenv("STUDYSTEP_LOADTEST_PASSWORD", "Loadtest@123"))
    args = cli.parse_args()
    args.jmeter_home = args.jmeter_home.resolve()
    if not (args.jmeter_home / "bin" / "ApacheJMeter.jar").is_file():
        cli.error("Invalid JMeter home.")
    if not (1 <= args.threads <= 2000 and 1 <= args.account_start <= 10000
            and args.account_start + args.threads - 1 <= 10000 and args.ramp >= 1 and 1 <= args.questions <= 8):
        cli.error("Invalid load parameters.")
    run(args)
