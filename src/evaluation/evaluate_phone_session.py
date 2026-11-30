"""
Steps 6 + 9: evaluate a session recorded by the Android app (Developer tools -> "Start guided test" / "Record session").

Copy the session folder from the phone to the PC first (Android Studio -> Device Explorer ->
/sdcard/Android/data/com.postureguard/files/sessions/<name>/ -> right click -> Save As), e.g. to
data/phone_sessions/<name>/. The folder contains frames.csv, battery.csv, meta.csv and (since Step 8) latency.csv.

Usage (from the repo root):
    python src/evaluation/evaluate_phone_session.py data/phone_sessions/20261122_201500_guided

Guided test (ground truth from the app's script) - three levels are evaluated:
    model    : every single model answer (new_prediction)
    smoothed : the 14-of-20 smoothed label, every frame
    sign     : the red "Bad posture" sign = what the user actually sees, every frame
each on all frames and "settled" (without the first SETTLE_S seconds of every step: the sign is designed to need
~6 s, so counting that delay as an error would be unfair), plus a per-step table (delay to the sign, false alarms)
and mild vs strong slouching.
Every session: battery and temperature summary from battery.csv.
Since Step 8: latency per mode from latency.csv (on-device model time / cloud round trip, server and network time,
cold start, errors, requests and data per minute) + latency.png. Compare sessions with compare_sessions.py.

Output: printed tables + evaluation_summary.csv, evaluation_steps.csv, timeline.png, latency.png in the session folder.
"""
import argparse
import os
import sys

import numpy as np
import pandas as pd

SETTLE_S = 6.0


def rates(gt, pred):
    """Accuracy / sensitivity (bad detected) / specificity (good recognised) in %, like batch_metryki_test.py."""
    gt, pred = np.asarray(gt, dtype=int), np.asarray(pred, dtype=int)
    tp = int(((gt == 1) & (pred == 1)).sum())
    tn = int(((gt == 0) & (pred == 0)).sum())
    fp = int(((gt == 0) & (pred == 1)).sum())
    fn = int(((gt == 1) & (pred == 0)).sum())
    n = len(gt)
    pct = lambda a, b: round(100.0 * a / b, 2) if b else float("nan")
    return {"n": n, "accuracy": pct(tp + tn, n), "sensitivity": pct(tp, tp + fn), "specificity": pct(tn, tn + fp)}


def load(folder):
    frames = pd.read_csv(os.path.join(folder, "frames.csv"))
    battery_path = os.path.join(folder, "battery.csv")
    battery = pd.read_csv(battery_path) if os.path.exists(battery_path) else None
    meta_path = os.path.join(folder, "meta.csv")
    meta = dict(pd.read_csv(meta_path, dtype=str).values) if os.path.exists(meta_path) else {}
    latency_path = os.path.join(folder, "latency.csv")
    latency = pd.read_csv(latency_path) if os.path.exists(latency_path) else None
    return frames, battery, meta, latency


def add_step_time(frames):
    """Seconds since the start of the current scenario step."""
    step_start = frames.groupby("step")["t_ms"].transform("min")
    frames["t_in_step_s"] = (frames["t_ms"] - step_start) / 1000.0
    return frames


def level_table(frames):
    """Model / smoothed / sign metrics on all frames and on settled frames."""
    rows = []
    evaluated = frames[frames["ground_truth"].isin([0, 1])]
    visible = evaluated[evaluated["person_visible"] == 1]
    for subset_name, subset in [("all", visible), ("settled", visible[visible["t_in_step_s"] >= SETTLE_S])]:
        model = subset[subset["new_prediction"].isin([0, 1])]
        for level, gt, pred in [
            ("model", model["ground_truth"], model["new_prediction"]),
            ("smoothed", subset["ground_truth"], subset["smoothed"]),
            ("sign", subset["ground_truth"], subset["sign_shown"]),
        ]:
            rows.append({"frames": subset_name, "level": level, **rates(gt, pred)})
    return pd.DataFrame(rows)


def kind_table(frames):
    """Mild vs strong slouching (and good), sign level, settled frames."""
    rows = []
    settled = frames[(frames["person_visible"] == 1) & (frames["t_in_step_s"] >= SETTLE_S)]
    for kind in ["good", "mild", "strong"]:
        part = settled[settled["segment"] == kind]
        if part.empty:
            continue
        model = part[part["new_prediction"].isin([0, 1])]
        target = 0 if kind == "good" else 1
        rows.append({
            "segment": kind,
            "model_correct_%": round(100 * (model["new_prediction"] == target).mean(), 2) if len(model) else float("nan"),
            "smoothed_correct_%": round(100 * (part["smoothed"] == target).mean(), 2),
            "sign_correct_%": round(100 * (part["sign_shown"] == target).mean(), 2),
        })
    return pd.DataFrame(rows)


def step_table(frames):
    """One row per scenario step: delay to the sign (bad steps), false-alarm time (good steps)."""
    rows = []
    for step, part in frames[frames["ground_truth"].isin([0, 1])].groupby("step"):
        kind = part["segment"].iloc[0]
        duration = (part["t_ms"].iloc[-1] - part["t_ms"].iloc[0]) / 1000.0
        sign_on = part[part["sign_shown"] == 1]
        frame_s = part["t_ms"].diff().fillna(0).clip(upper=500) / 1000.0
        row = {
            "step": int(step),
            "segment": kind,
            "duration_s": round(duration, 1),
            "person_visible_%": round(100 * part["person_visible"].mean(), 1),
            "model_bad_%": round(100 * (part.loc[part["new_prediction"] >= 0, "new_prediction"] == 1).mean(), 1),
            "sign_shown_%": round(100 * part["sign_shown"].mean(), 1),
        }
        if kind == "good":
            row["false_sign_s"] = round(float(frame_s[part["sign_shown"] == 1].sum()), 1)
            row["sign_delay_s"] = ""
        else:
            row["false_sign_s"] = ""
            row["sign_delay_s"] = round(float(sign_on["t_in_step_s"].iloc[0]), 1) if len(sign_on) else "never"
        rows.append(row)
    return pd.DataFrame(rows)


def false_alarms(frames):
    """Number of times the red sign switched ON while the user was told to sit straight."""
    f = frames[frames["ground_truth"].isin([0, 1])].reset_index(drop=True)
    turned_on = (f["sign_shown"] == 1) & (f["sign_shown"].shift(fill_value=0) == 0)
    return int((turned_on & (f["ground_truth"] == 0)).sum())


def battery_summary(battery):
    if battery is None or battery.empty:
        return None
    hours = (battery["t_ms"].iloc[-1] - battery["t_ms"].iloc[0]) / 3_600_000
    discharging = battery[battery["charging"] == 0]
    drain_per_hour = float("nan")
    if len(discharging) >= 2:
        h = (discharging["t_ms"].iloc[-1] - discharging["t_ms"].iloc[0]) / 3_600_000
        if h > 0:
            drain_per_hour = round((discharging["battery_percent"].iloc[0] - discharging["battery_percent"].iloc[-1]) / h, 2)
    current = pd.to_numeric(battery["current_ua"], errors="coerce").dropna()
    return {
        "duration_min": round(hours * 60, 1),
        "battery_start_%": int(battery["battery_percent"].iloc[0]),
        "battery_end_%": int(battery["battery_percent"].iloc[-1]),
        "charging_whole_time": bool((battery["charging"] == 1).all()),
        "drain_%_per_hour (unplugged part)": drain_per_hour,
        "temperature_start_C": float(battery["temperature_c"].iloc[0]),
        "temperature_max_C": float(battery["temperature_c"].max()),
        "thermal_status_max (0=none..6=shutdown)": int(battery["thermal_status"].max()),
        "mean_current_mA (sign depends on phone)": round(float(current.mean()) / 1000, 1) if len(current) else float("nan"),
    }


def p95(values):
    """Nearest-rank 95th percentile, the same as the app's Developer panel (LatencyStats.percentile)."""
    values = np.sort(np.asarray(values, dtype=float))
    if len(values) == 0:
        return float("nan")
    return float(values[int(np.ceil(0.95 * len(values))) - 1])


def latency_summary(latency, duration_s):
    """Step 8/9: one dict per mode found in latency.csv (normally one mode per session)."""
    if latency is None or latency.empty:
        return []
    minutes = duration_s / 60 if duration_s else float("nan")
    out = []
    for mode, part in latency.groupby("mode"):
        ok = part[part["ok"] == 1]
        rt = ok["round_trip_ms"]
        r = {
            "mode": mode,
            "answers": len(part),                                  # cloud: requests, on-device: model runs
            "errors": int((part["ok"] == 0).sum()),
            "error_%": round(100 * (part["ok"] == 0).mean(), 2),
            "samples_per_answer": round(float(part["samples"].mean()), 2),
            "answers_per_min": round(len(part) / minutes, 1) if minutes else float("nan"),
            "mean_ms": round(float(rt.mean()), 3) if len(rt) else float("nan"),
            "median_ms": round(float(rt.median()), 3) if len(rt) else float("nan"),
            "p95_ms": round(p95(rt), 3),
            "max_ms": round(float(rt.max()), 3) if len(rt) else float("nan"),
        }
        if mode == "cloud":
            server = pd.to_numeric(ok["server_ms"], errors="coerce")
            network = pd.to_numeric(ok["network_ms"], errors="coerce").dropna()
            rest = rt.iloc[1:]  # without the first request (possible cold start of the server)
            r.update({
                "first_request_ms (cold start?)": round(float(rt.iloc[0]), 1) if len(rt) else float("nan"),
                "mean_without_first_ms": round(float(rest.mean()), 1) if len(rest) else float("nan"),
                "p95_without_first_ms": round(p95(rest), 1),
                "server_mean_ms": round(float(server.mean()), 3),
                "network_mean_ms": round(float(network.mean()), 1) if len(network) else float("nan"),
                "network_p95_ms": round(p95(network), 1),
                "network_share_%": round(100 * float(network.sum()) / float(rt.sum()), 1) if rt.sum() else float("nan"),
                # how long the OLDEST sample of a batch waited on the phone; on average a sample waits about half
                "batch_wait_mean_ms": round(float(part["wait_ms"].mean()), 1),
                "extra_delay_oldest_sample_ms": round(float((ok["wait_ms"] + ok["round_trip_ms"]).mean()), 1),
                "upload_kB_per_min": round(part["request_bytes"].sum() / 1024 / minutes, 2) if minutes else float("nan"),
                "download_kB_per_min": round(part["response_bytes"].sum() / 1024 / minutes, 2) if minutes else float("nan"),
                "last_error": str(part.loc[part["ok"] == 0, "error"].iloc[-1]) if (part["ok"] == 0).any() else "",
            })
        out.append(r)
    return out


def plot_latency(latency, out_path):
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        return
    fig, ax = plt.subplots(figsize=(12, 3.8))
    for mode, part in latency.groupby("mode"):
        ok = part[part["ok"] == 1]
        ax.scatter(ok["t_ms"] / 1000, ok["round_trip_ms"], s=6, label=f"{mode}: round trip" if mode == "cloud" else f"{mode}: model time")
        err = part[part["ok"] == 0]
        if len(err):
            ax.scatter(err["t_ms"] / 1000, err["round_trip_ms"], marker="x", color="#c62828", s=25, label=f"{mode}: failed request")
    ax.set_yscale("log")
    ax.set_xlabel("time [s]")
    ax.set_ylabel("ms (log scale)")
    ax.set_title("Latency per answer")
    ax.legend(loc="upper left", bbox_to_anchor=(1.0, 1.0), fontsize=8)
    fig.tight_layout()
    fig.savefig(out_path, dpi=130)
    plt.close(fig)
    print(f"Saved {out_path}")


def plot_timeline(frames, out_path):
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        print("matplotlib not installed - no timeline.png")
        return
    t = frames["t_ms"] / 1000.0
    fig, ax = plt.subplots(figsize=(14, 4.5))
    colors = {"good": "#c8e6c9", "mild": "#ffe0b2", "strong": "#ffcdd2", "prepare": "#eeeeee"}
    for _, part in frames.groupby("step"):
        seg = part["segment"].iloc[0]
        if isinstance(seg, str) and seg in colors:
            ax.axvspan(part["t_ms"].iloc[0] / 1000, part["t_ms"].iloc[-1] / 1000, color=colors[seg], alpha=0.8, lw=0)
            ax.text((part["t_ms"].iloc[0] + part["t_ms"].iloc[-1]) / 2000, 1.32, seg, ha="center", fontsize=9)
    model = frames[frames["new_prediction"] >= 0]
    ax.scatter(model["t_ms"] / 1000, model["new_prediction"] * 1.0 + 0.04, s=4, color="#757575", label="model answer")
    ax.step(t, frames["smoothed"] * 0.9 + 0.05, where="post", color="#1565c0", lw=1.2, label="smoothed (14 of 20)")
    ax.step(t, frames["sign_shown"] * 0.8 + 0.1, where="post", color="#c62828", lw=2, label='red "Bad posture" sign')
    ax.step(t, frames["ground_truth"].clip(lower=0) * 1.0, where="post", color="black", lw=1, ls="--", label="ground truth (script)")
    ax.set_ylim(-0.15, 1.45)
    ax.set_yticks([0, 1], ["good", "bad"])
    ax.set_xlabel("time [s]")
    ax.set_title("Phone guided test: script vs app output")
    ax.legend(loc="upper left", bbox_to_anchor=(1.0, 1.0), fontsize=8)
    fig.tight_layout()
    fig.savefig(out_path, dpi=130)
    plt.close(fig)
    print(f"Saved {out_path}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("session", help="folder with frames.csv / battery.csv / meta.csv")
    args = ap.parse_args()

    frames, battery, meta, latency = load(args.session)
    pd.set_option("display.width", 200)
    print(f"Session: {args.session}")
    for k in ["type", "started", "phone", "android", "classifier_mode", "server_url", "scenario"]:
        if k in meta:
            print(f"  {k}: {meta[k]}")
    duration = (frames["t_ms"].iloc[-1] - frames["t_ms"].iloc[0]) / 1000 if len(frames) else 0
    fps = len(frames) / duration if duration else float("nan")
    print(f"  frames: {len(frames)} in {duration:.0f} s ({fps:.1f} FPS), "
          f"person visible {100 * frames['person_visible'].mean():.1f}%, "
          f"model runs {int((frames['new_prediction'] >= 0).sum())} "
          f"({(frames['new_prediction'] >= 0).sum() / duration if duration else float('nan'):.1f}/s)")

    summary_rows = []
    if (frames["ground_truth"] >= 0).any():
        frames = add_step_time(frames)
        levels = level_table(frames)
        print(f"\n== Accuracy (person visible; 'settled' = without the first {SETTLE_S:.0f} s of each step) ==")
        print(levels.to_string(index=False))
        kinds = kind_table(frames)
        print("\n== Mild vs strong slouching (settled frames, % of time correct) ==")
        print(kinds.to_string(index=False))
        steps = step_table(frames)
        print("\n== Per step ==")
        print(steps.to_string(index=False))
        fa = false_alarms(frames)
        print(f"\nFalse alarms (red sign switched on while sitting straight): {fa}")
        steps.to_csv(os.path.join(args.session, "evaluation_steps.csv"), index=False)
        summary_rows += [{"metric": f"{r['level']}_{r['frames']}_{m}", "value": r[m]}
                         for _, r in levels.iterrows() for m in ["accuracy", "sensitivity", "specificity"]]
        summary_rows += [{"metric": f"{r['segment']}_sign_correct_%", "value": r["sign_correct_%"]} for _, r in kinds.iterrows()]
        delays = pd.to_numeric(steps.loc[steps["segment"] != "good", "sign_delay_s"], errors="coerce")
        summary_rows.append({"metric": "mean_sign_delay_s", "value": round(float(delays.mean()), 2)})
        summary_rows.append({"metric": "false_alarms", "value": fa})
        plot_timeline(frames, os.path.join(args.session, "timeline.png"))
    else:
        print("\n(no ground truth: free recording - only battery / heat)")

    bat = battery_summary(battery)
    if bat:
        print("\n== Battery / heat ==")
        for k, v in bat.items():
            print(f"  {k}: {v}")
        summary_rows += [{"metric": k, "value": v} for k, v in bat.items()]

    lat = latency_summary(latency, duration)
    if lat:
        print("\n== Latency (latency.csv; on_device = model time on the phone, cloud = send -> answer per request) ==")
        for r in lat:
            print(f"  [{r['mode']}]")
            for k, v in r.items():
                if k != "mode":
                    print(f"    {k}: {v}")
            summary_rows += [{"metric": f"latency_{r['mode']}_{k}", "value": v} for k, v in r.items() if k != "mode"]
        plot_latency(latency, os.path.join(args.session, "latency.png"))
    elif latency is None:
        print("\n(no latency.csv: recorded before Step 8)")

    summary_rows.insert(0, {"metric": "classifier_mode", "value": meta.get("classifier_mode", "ON_DEVICE (before Step 8)")})
    summary_rows.append({"metric": "fps", "value": round(fps, 1)})
    pd.DataFrame(summary_rows).to_csv(os.path.join(args.session, "evaluation_summary.csv"), index=False)
    print(f"\nSaved {os.path.join(args.session, 'evaluation_summary.csv')}")


if __name__ == "__main__":
    sys.exit(main())
