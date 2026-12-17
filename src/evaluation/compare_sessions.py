"""
Step 9: on-device vs cloud comparison table from several evaluated phone sessions.

First evaluate every session (writes evaluation_summary.csv into its folder):
    python src/evaluation/evaluate_phone_session.py data/phone_sessions/<name>
Then compare them (from the repo root):
    python src/evaluation/compare_sessions.py data/phone_sessions/<on_device_run> data/phone_sessions/<cloud_run> ...

The mode of each session comes from its meta.csv (classifier_mode; sessions recorded before Step 8 = on-device).
Output:
  - per session: one column per session, the key metrics as rows
  - per mode:    the mean over all sessions of that mode (e.g. two guided runs each)
Saved as CSV (default data/phone_sessions/comparison_sessions.csv and comparison_modes.csv) and printed as Markdown
tables, ready for the report.
"""
import argparse
import math
import os
import sys

import pandas as pd

# (label in the table, metric name in evaluation_summary.csv). Latency rows exist only for the matching mode.
KEY_METRICS = [
    ("Sign accuracy, settled frames [%]", "sign_settled_accuracy"),
    ("Sign sensitivity, settled [%]", "sign_settled_sensitivity"),
    ("Sign specificity, settled [%]", "sign_settled_specificity"),
    ("Model accuracy, all frames [%]", "model_all_accuracy"),
    ("Mean delay to the red sign [s]", "mean_sign_delay_s"),
    ("False alarms", "false_alarms"),
    ("On-device: model time mean [ms]", "latency_on_device_mean_ms"),
    ("On-device: model time p95 [ms]", "latency_on_device_p95_ms"),
    ("Cloud: round trip mean [ms]", "latency_cloud_mean_ms"),
    ("Cloud: round trip median [ms]", "latency_cloud_median_ms"),
    ("Cloud: round trip p95 [ms]", "latency_cloud_p95_ms"),
    ("Cloud: first request (cold start?) [ms]", "latency_cloud_first_request_ms (cold start?)"),
    ("Cloud: server model time mean [ms]", "latency_cloud_server_mean_ms"),
    ("Cloud: network time mean [ms]", "latency_cloud_network_mean_ms"),
    ("Cloud: network share of round trip [%]", "latency_cloud_network_share_%"),
    ("Cloud: extra delay of oldest sample in a batch [ms]", "latency_cloud_extra_delay_oldest_sample_ms"),
    ("Cloud: requests per minute", "latency_cloud_answers_per_min"),
    ("Cloud: failed requests [%]", "latency_cloud_error_%"),
    ("Cloud: upload [kB/min]", "latency_cloud_upload_kB_per_min"),
    ("Cloud: download [kB/min]", "latency_cloud_download_kB_per_min"),
    ("Battery drain, unplugged [%/h]", "drain_%_per_hour (unplugged part)"),
    ("Temperature max [°C]", "temperature_max_C"),
    ("Pose FPS", "fps"),
]


def mode_of(folder):
    meta_path = os.path.join(folder, "meta.csv")
    if os.path.exists(meta_path):
        meta = dict(pd.read_csv(meta_path, dtype=str).values)
        if "classifier_mode" in meta:
            return "on_device" if meta["classifier_mode"] == "ON_DEVICE" else meta["classifier_mode"].lower()
    return "on_device"  # recorded before Step 8: only on-device existed


def load_summary(folder):
    path = os.path.join(folder, "evaluation_summary.csv")
    if not os.path.exists(path):
        sys.exit(f"{path} not found: run evaluate_phone_session.py on {folder} first")
    s = pd.read_csv(path, dtype={"value": str})
    return dict(zip(s["metric"], s["value"]))


def as_number(value):
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return None if math.isnan(number) else number  # "nan" (e.g. no unplugged part) must not poison the mean


def table(df):
    """Markdown table for the report if `tabulate` is installed, plain text otherwise."""
    try:
        return df.to_markdown()
    except ImportError:
        return df.to_string()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("sessions", nargs="+", help="evaluated session folders")
    ap.add_argument("--out", default=os.path.join("data", "phone_sessions"), help="folder for the comparison CSVs")
    args = ap.parse_args()

    columns, modes = {}, {}
    for folder in args.sessions:
        name = os.path.basename(os.path.normpath(folder))
        mode = mode_of(folder)
        summary = load_summary(folder)
        label = f"{mode}: {name}"
        columns[label] = [summary.get(metric, "") for _, metric in KEY_METRICS]
        modes.setdefault(mode, []).append(summary)

    per_session = pd.DataFrame(columns, index=[label for label, _ in KEY_METRICS])
    per_session = per_session[(per_session != "").any(axis=1)]  # drop metrics no session has

    per_mode = {}
    for mode, summaries in modes.items():
        values = []
        for _, metric in KEY_METRICS:
            numbers = [n for n in (as_number(s.get(metric)) for s in summaries) if n is not None]
            values.append(round(sum(numbers) / len(numbers), 2) if numbers else "")
        per_mode[f"{mode} (n={len(summaries)})"] = values
    per_mode = pd.DataFrame(per_mode, index=[label for label, _ in KEY_METRICS])
    per_mode = per_mode[(per_mode != "").any(axis=1)]

    os.makedirs(args.out, exist_ok=True)
    per_session.to_csv(os.path.join(args.out, "comparison_sessions.csv"))
    per_mode.to_csv(os.path.join(args.out, "comparison_modes.csv"))

    print("== Per session ==\n")
    print(table(per_session))
    print("\n== Per mode (mean over its sessions) ==\n")
    print(table(per_mode))
    print(f"\nSaved {os.path.join(args.out, 'comparison_sessions.csv')} and comparison_modes.csv")


if __name__ == "__main__":
    sys.exit(main())
