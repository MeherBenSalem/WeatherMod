#!/usr/bin/env python3
"""Unpacks the pictures a Game QA job printed into its log:  shots_from_log.py job.log out/"""
import base64
import io
import re
import sys
import tarfile
from pathlib import Path

log, out = Path(sys.argv[1]).read_text(encoding='utf-8', errors='replace'), Path(sys.argv[2])
lines = [re.sub(r'^\S+Z ', '', line) for line in log.splitlines()]
start, end = lines.index('----- BEGIN SHOTS -----'), lines.index('----- END SHOTS -----')
out.mkdir(parents=True, exist_ok=True)
with tarfile.open(fileobj=io.BytesIO(base64.b64decode(''.join(lines[start + 1:end])))) as tar:
    tar.extractall(out, filter='data')
print(len(list(out.iterdir())), 'pictures in', out)
