#!/usr/bin/env python3
"""Entry point: python3 main.py or key-pilot CLI."""
import sys
from pathlib import Path

_src_dir = str(Path(__file__).parent.resolve())
if _src_dir not in sys.path:
    sys.path.insert(0, _src_dir)

from config import DEFAULTS, MIN_BITS
from core import generate, validate, pick, copy_keys, remove_keys


def main():
    """CLI entry point and command router."""
    argv = sys.argv[1:]

    if not argv:
        # No arguments - launch TUI
        try:
            from tui import run as tui_run
            tui_run()
        except ModuleNotFoundError:
            print("TUI not available (curses not supported), running in CLI mode.")
        return 0

    command = argv[0]
    cfg = dict(DEFAULTS)

    if command == "generate":
        try:
            log = ["Generating..."]
            results = generate(cfg)
            log += validate(cfg)[1]
            for line in log:
                print(line)
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command == "validate":
        try:
            ok, messages = validate(cfg)
            for m in messages:
                print(m)
            return 0 if ok else 1
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command == "copy":
        if len(argv) < 2:
            print("Usage: key-pilot copy <which> [which: both|private|public]")
            print("       key-pilot copy -d <dest_dir> <which>")
            return 1
        which = argv[1]
        dest_dir = "./key_copy"
        idx = 2
        while idx < len(argv):
            if argv[idx] in ("-d", "--dest"):
                if idx + 1 < len(argv):
                    dest_dir = argv[idx + 1]
                idx += 1
            else:
                idx += 1
        try:
            results = copy_keys(cfg, which, dest_dir)
            for line in results:
                print(line)
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command == "remove":
        if len(argv) < 2:
            print("Usage: key-pilot remove <which> [which: both|private|public]")
            return 1
        which = argv[1]
        try:
            c = input(f"Really remove {which}? (y/N): ")
            results = remove_keys(cfg, which) if c.lower() == "y" else ["Cancelled."]
            for line in results:
                print(line)
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command == "settings":
        try:
            # Import tui only for settings (but may fail on Windows)
            try:
                from tui import settings as tui_settings
                tui_settings(None, cfg)
            except ModuleNotFoundError:
                print("Settings update skipped (TUI not available).")
            print("Settings updated.")
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command == "pick":
        if len(argv) < 2:
            print("Usage: key-pilot pick <which> [which: both|private|public]")
            return 1
        which = argv[1]
        try:
            result = pick(cfg, which)
            for k, v in result.items():
                print(f"{k}: {v}")
        except Exception as e:
            print(f"ERROR: {e}")
            return 1

    elif command in ("help", "-h", "--help"):
        print("""key-pilot - RSA key management tool

Commands:
  generate     Generate new RSA key pair and validate
  validate     Validate existing key pair
  copy         Copy keys to destination folder
  remove       Remove keys (with confirmation)
  pick         Show which keys to select
  settings     Change key configuration
  help         Show this help message

Configuration (from config.py DEFAULTS):
  Path: {path}
  Bits: {bits}
  Private: {private}
  Public: {public}
""".format(**DEFAULTS))

    else:
        print(f"Unknown command: {command}")
        print("Run key-pilot help for available commands.")
        return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())