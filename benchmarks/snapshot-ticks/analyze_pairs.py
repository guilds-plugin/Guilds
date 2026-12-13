#!/usr/bin/env python3
"""Summarize paired synchronous/snapshot autosave tick traces."""

from pathlib import Path
import statistics
import sys


directory = Path(sys.argv[1])
pairs = int(sys.argv[2]) if len(sys.argv) > 2 else 5
baseline_peaks = []
snapshot_peaks = []
changes = []


def read(path):
    return [int(value) for value in path.read_text().splitlines()]


for pair in range(1, pairs + 1):
    baseline = read(directory / f"pair-{pair:02d}-baseline.csv")
    snapshot = read(directory / f"pair-{pair:02d}-snapshot.csv")
    baseline_window = baseline[1190:1205]
    snapshot_window = snapshot[1190:1205]
    if len(baseline_window) != 15 or len(snapshot_window) != 15:
        raise SystemExit(f"pair {pair} does not contain the full 15-sample autosave window")
    before = max(baseline_window)
    after = max(snapshot_window)
    baseline_peaks.append(before)
    snapshot_peaks.append(after)
    changes.append(after - before)
    reduction = (before - after) / before * 100 if before else 0
    print(
        f"pair={pair} baseline_samples={len(baseline)} snapshot_samples={len(snapshot)} "
        f"baseline_window_peak_ms={before} snapshot_window_peak_ms={after} "
        f"change_ms={after - before} reduction_percent={reduction:.1f}"
    )


median_before = statistics.median(baseline_peaks)
median_after = statistics.median(snapshot_peaks)
median_change = statistics.median(changes)
reduction = (median_before - median_after) / median_before * 100 if median_before else 0
print(
    f"pairs={pairs} median_baseline_peak_ms={median_before:g} "
    f"median_snapshot_peak_ms={median_after:g} median_paired_change_ms={median_change:g} "
    f"median_peak_reduction_percent={reduction:.1f} "
    f"baseline_range_ms={min(baseline_peaks)}..{max(baseline_peaks)} "
    f"snapshot_range_ms={min(snapshot_peaks)}..{max(snapshot_peaks)}"
)
