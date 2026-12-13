#!/usr/bin/env python3
"""Summarize per-tick millisecond traces and the first autosave window."""

from pathlib import Path
import statistics
import sys


def read(path):
    return [int(value) for value in Path(path).read_text().splitlines()]


def percentile(values, fraction):
    return sorted(values)[int(fraction * (len(values) - 1))]


def report(label, values):
    window = values[1190:1205]
    print(
        f"{label}: samples={len(values)} median_ms={statistics.median(values):g} "
        f"p95_ms={percentile(values, .95)} p99_ms={percentile(values, .99)} "
        f"max_ms={max(values)} autosave_window_max_ms={max(window)} "
        f"autosave_window_samples={len(window)}"
    )
    return max(window)


baseline = read(sys.argv[1])
snapshot = read(sys.argv[2])
before = report("synchronous", baseline)
after = report("snapshot", snapshot)
print(f"autosave_peak_change_ms={after - before}")
print(f"autosave_peak_reduction_percent={(before - after) / before * 100:.1f}")
