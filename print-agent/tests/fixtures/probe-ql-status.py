#!/usr/bin/env python3
"""Reads a Brother QL printer's 32-byte status, and nothing else.

Label printers plan (docs/superpowers/plans/2026-09-28-label-printers.md), task 15. Sends exactly:
200 x 0x00 (invalidate), ESC @ (initialize), ESC i S (status information request) -- the raster
command reference's status request. None of these feeds, cuts or prints. Prints the reply as hex.

    sudo python3 probe-ql-status.py /dev/usb/lp1
"""
import os
import select
import sys
import time

dev = sys.argv[1] if len(sys.argv) > 1 else "/dev/usb/lp1"
fd = os.open(dev, os.O_RDWR | os.O_NONBLOCK)
try:
    os.write(fd, b"\x00" * 200 + b"\x1b@" + b"\x1biS")
    reply = b""
    deadline = time.monotonic() + 3.0
    while len(reply) < 32 and time.monotonic() < deadline:
        select.select([fd], [], [], 0.1)
        try:
            chunk = os.read(fd, 32 - len(reply))
        except BlockingIOError:
            chunk = b""
        reply += chunk
    print(reply.hex())
    sys.exit(0 if len(reply) == 32 else 2)
finally:
    os.close(fd)
