"""Summarize the 10-second buckets in the held phase of a StudyStep list test."""
import argparse
import csv
import json
import math
from pathlib import Path


def profile(run_directory):
    info = dict(line.split("=", 1) for line in (run_directory / "run-info.txt").read_text(
        encoding="utf-8-sig").splitlines() if "=" in line)
    if info.get("Plan") != "steady":
        raise ValueError("Expected results from the exam-steady JMeter plan.")

    ramp_ms = int(info["RampSeconds"]) * 1000
    hold_seconds = int(info["HoldSeconds"])
    interval_ms = hold_seconds * 1000
    n_buckets = (interval_ms + 9999) // 10_000
    bucket_counts = [0] * n_buckets
    elapsed = []
    http_count = http_errors = list_errors = 0

    with (run_directory / "results.jtl").open(newline="", encoding="utf-8-sig") as source:
        # JMeter writes samples as they finish, so the first CSV row need not have the earliest start.
        first_start = min((int(sample["timeStamp"]) for sample in csv.DictReader(source)), default=None)
        if first_start is None:
            raise ValueError("The JTL has no HTTP samples.")
        source.seek(0)
        for sample in csv.DictReader(source):
            timestamp = int(sample["timeStamp"])
            http_count += 1
            failed = sample["success"] != "true"
            http_errors += failed
            if sample["label"] != "02 Repeated browse available exams":
                continue
            offset = timestamp - first_start - ramp_ms
            if 0 <= offset < interval_ms:
                elapsed.append(int(sample["elapsed"]))
                list_errors += failed
                bucket_counts[offset // 10_000] += 1

    if not elapsed:
        raise ValueError("No exam-list requests in the steady interval.")
    elapsed.sort()
    p95 = elapsed[math.ceil(len(elapsed) * .95) - 1]
    p99 = elapsed[math.ceil(len(elapsed) * .99) - 1]
    return {
        "threads": int(info["Threads"]),
        "ramp_seconds": ramp_ms // 1000,
        "hold_seconds": hold_seconds,
        "think_time_ms": int(info["ThinkTimeMs"]),
        "total_http_samples": http_count,
        "total_http_errors": http_errors,
        "steady_list_samples": len(elapsed),
        "steady_list_errors": list_errors,
        "steady_list_qps": round(len(elapsed) / hold_seconds, 2),
        "steady_list_p95_ms": p95,
        "steady_list_p99_ms": p99,
        "bucket_qps": [
            round(count * 1000 / min(10_000, interval_ms - i * 10_000), 2)
            for i, count in enumerate(bucket_counts)
        ],
    }


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("run_directory", type=Path)
    args = cli.parse_args()
    result = profile(args.run_directory)
    print(json.dumps(result, indent=2))
