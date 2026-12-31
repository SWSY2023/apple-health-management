#!/usr/bin/env python3
"""Export the existing date-only TS records without changing dates or inventing timestamps."""
import argparse
import json
import re
from datetime import date
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--output", type=Path, default=Path("import/private/legacy-measurements.json"),
                        help="Destination JSON file (default: %(default)s)")
    args = parser.parse_args()
    text = args.source.read_text(encoding="utf-8")
    rows = re.findall(
        r"\{\s*date:\s*'([^']+)',\s*bodyWeight:\s*([\d.]+),"
        r"\s*bodyFatPercentage:\s*([\d.]+),\s*leanBodyMass:\s*[\d.]+\s*\}",
        text,
    )
    if not rows or len(rows) != len(re.findall(r"\{\s*date:\s*'", text)):
        parser.error("Unrecognized TS data format; no partial export was written.")
    measurements = []
    seen = set()
    for day, weight, fat in rows:
        date.fromisoformat(day)
        if day in seen:
            parser.error(f"Duplicate date: {day}")
        seen.add(day)
        measurements.append({"date": day, "bodyWeight": float(weight), "bodyFatPercentage": float(fat)})
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps({"measurements": measurements}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Exported {len(measurements)} records to {args.output}; dates are unchanged.")


if __name__ == "__main__":
    main()
