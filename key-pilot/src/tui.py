"""Curses interface."""
import curses

import core
from config import DEFAULTS, MIN_BITS

MENU = [
    "Generate (generate + validate)",
    "Validate",
    "Copy",
    "Remove",
    "Settings",
    "Quit"
]

def prompt(scr, label, default=""):
    h, _ = scr.getmaxyx()
    scr.move(h - 2, 0)
    scr.clrtoeol()
    text = f"{label} [{default}]: "
    scr.addstr(h - 2, 2, text, curses.A_BOLD)
    curses.echo()
    curses.curs_set(1)
    s = scr.getstr(h - 2, 2 + len(text), 200).decode().strip()
    curses.noecho()
    curses.curs_set(0)
    return s or default


def choose(scr, title, options):
    idx = 0
    while True:
        scr.erase()
        scr.addstr(1, 2, title, curses.A_BOLD)
        for i, o in enumerate(options):
            attr = curses.A_REVERSE if i == idx else curses.A_NORMAL
            scr.addstr(3 + i, 4, f" {o} ", attr)
        scr.addstr(4 + len(options), 2, "Up/Down select, Enter confirm, q cancel")
        k = scr.getch()
        if k in (curses.KEY_UP, ord("k")):
            idx = (idx - 1) % len(options)
        elif k in (curses.KEY_DOWN, ord("j")):
            idx = (idx + 1) % len(options)
        elif k in (10, 13, curses.KEY_ENTER):
            return options[idx]
        elif k in (ord("q"), 27):
            return None


def settings(scr, cfg):
    cfg["path"] = prompt(scr, "Folder path", cfg["path"])
    while True:
        b = prompt(scr, "Key bits", cfg["bits"])
        if b.isdigit() and int(b) >= MIN_BITS:
            cfg["bits"] = b
            break
    cfg["private"] = prompt(scr, "Private file name", cfg["private"])
    cfg["public"] = prompt(scr, "Public file name", cfg["public"])


def draw(scr, cfg, idx, log):
    scr.erase()
    h, w = scr.getmaxyx()
    scr.addstr(0, 0, " RSA KEY TOOL ".center(w - 1, "="), curses.A_BOLD)
    scr.addstr(2, 2, f"Folder : {cfg['path']}")
    scr.addstr(3, 2, f"Bits   : {cfg['bits']}")
    scr.addstr(4, 2, f"Private: {cfg['private']}")
    scr.addstr(5, 2, f"Public : {cfg['public']}")
    for i, m in enumerate(MENU):
        attr = curses.A_REVERSE if i == idx else curses.A_NORMAL
        scr.addstr(7 + i, 4, f" {m} ", attr)
    scr.addstr(14, 2, "-" * max(0, w - 4))
    for i, line in enumerate(log[-max(1, h - 17):]):
        scr.addstr(15 + i, 2, line[: w - 4])
    scr.addstr(h - 1, 0, " Up/Down move | Enter select | q quit "[: w - 1])
    scr.refresh()


def run(scr):
    curses.curs_set(0)
    cfg = dict(DEFAULTS)
    idx, log = 0, ["Ready."]
    while True:
        draw(scr, cfg, idx, log)
        k = scr.getch()
        if k in (curses.KEY_UP, ord("k")):
            idx = (idx - 1) % len(MENU)
        elif k in (curses.KEY_DOWN, ord("j")):
            idx = (idx + 1) % len(MENU)
        elif k == ord("q"):
            return
        elif k in (10, 13, curses.KEY_ENTER):
            try:
                if idx == 0:
                    log = ["Generating..."]
                    draw(scr, cfg, idx, log)
                    log = core.generate(cfg)
                    log += core.validate(cfg)[1]
                elif idx == 1:
                    log = core.validate(cfg)[1]
                elif idx == 2:
                    w = choose(scr, "Copy which key?", ["both", "private", "public"])
                    if w:
                        dest = prompt(scr, "Copy to folder", "./key_copy")
                        log = core.copy_keys(cfg, w, dest)
                elif idx == 3:
                    w = choose(scr, "Remove which key?", ["both", "private", "public"])
                    if w:
                        c = prompt(scr, f"Really remove {w}? (y/N)", "n")
                        log = (core.remove_keys(cfg, w)
                               if c.lower() == "y" else ["Cancelled."])
                elif idx == 4:
                    settings(scr, cfg)
                    log = ["Settings updated."]
                else:
                    return
            except Exception as e:
                log = [f"ERROR: {e}"]