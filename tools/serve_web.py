#!/usr/bin/env python3
"""Serves web/dist like `python3 -m http.server`, but tells browsers to recheck every file.

The plain server sends no Cache-Control, so browsers may keep showing an old build after a rebuild.
Usage (from the repository root): python3 tools/serve_web.py [--bind ADDRESS] [PORT]
"""
import argparse
import functools
import http.server
from pathlib import Path

DIST = Path(__file__).resolve().parent.parent / "web" / "dist"


class NoCacheHandler(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-cache, must-revalidate")
        super().end_headers()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("port", nargs="?", type=int, default=8000)
    args = parser.parse_args()
    handler = functools.partial(NoCacheHandler, directory=str(DIST))
    with http.server.ThreadingHTTPServer((args.bind, args.port), handler) as server:
        print(f"Serving {DIST} at http://{args.bind}:{args.port}/")
        server.serve_forever()


if __name__ == "__main__":
    main()
