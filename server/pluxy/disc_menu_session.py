"""Run a Blu-ray menu with Pluxy's packaged PC engine and relay its frames."""
from __future__ import annotations

import atexit
import json
import os
import re
import secrets
import subprocess
import tempfile
import threading
import time
from pathlib import Path

from .discs import Disc, DiscError
from .tools import NO_WINDOW


def menu_engine() -> Path | None:
    if os.name != "nt":
        return None
    root = Path(__file__).resolve().parents[2]
    return next((path for path in (root / "media/mpv.exe", root / "dist-pc/app/media/mpv.exe")
                 if path.is_file()), None)


class MenuSession:
    def __init__(self, engine: Path, path: str, disc: Disc, owner: tuple[str, str]):
        self.owner = owner
        self.id = secrets.token_hex(16)
        self.titles = {int(title.key[2:]): title for title in disc.titles}
        self.cache = tempfile.TemporaryDirectory(prefix="pluxy-bd-menu-")
        self.root = Path(self.cache.name)
        self.pipe_name = rf"\\.\pipe\pluxy-bd-{self.id}"
        self.pipe = None
        self.sequence = 0
        self.started = time.monotonic()
        self.last_frame = 0.0
        self.frame = None
        self.selected = False
        self.seen_menu = False
        self.ready = False
        self.editions = {}
        self.lock = threading.RLock()
        self.closed = False
        self.expired = threading.Timer(25, self.close)
        self.expired.daemon = True
        env = os.environ.copy()
        jar = engine.parent / "bdj/libbluray-j2se-1.5.0.jar"
        if jar.is_file():
            env["LIBBLURAY_CP"] = str(jar)
        env["LIBBLURAY_CACHE_DIR"] = str(self.root)
        try:
            self.process = subprocess.Popen([
                str(engine), "--no-config", "--no-terminal", "--load-scripts=no", "--osc=no",
                "--vo=null", "--ao=null", "--vf=scale=960:-2", "--screenshot-sw=yes",
                "--screenshot-jpeg-quality=88", "--disc-menu=yes", "--cache=no",
                "--idle=yes", "--no-resume-playback", "--keep-open=yes",
                f"--input-ipc-server={self.pipe_name}", f"--bluray-device={path}", "--", "bd://",
            ], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL, creationflags=NO_WINDOW)
        except OSError:
            self.cache.cleanup()
            raise
        self._touch()

    def _touch(self):
        self.expired.cancel()
        self.expired = threading.Timer(25, self.close)
        self.expired.daemon = True
        self.expired.start()

    def close(self):
        with self.lock:
            if self.closed:
                return
            self.closed = True
            self.expired.cancel()
            self.process.kill()
            self.process.wait(timeout=5)
            if self.pipe is not None:
                self.pipe.close()
            self.cache.cleanup()

    def _command(self, *command):
        self.sequence += 1
        timeout = threading.Timer(5, self.process.kill)
        timeout.daemon = True
        timeout.start()
        try:
            self.pipe.write((json.dumps({"command": command, "request_id": self.sequence}) + "\n").encode())
            while line := self.pipe.readline(1024 * 1024):
                reply = json.loads(line)
                if reply.get("request_id") == self.sequence:
                    return reply.get("data") if reply.get("error") == "success" else None
        except (OSError, ValueError) as exc:
            raise DiscError("Le moteur du menu Blu-ray ne répond plus.") from exc
        finally:
            timeout.cancel()
        raise DiscError("Le moteur du menu Blu-ray s’est arrêté.")

    def snapshot(self, action: str | None = None):
        with self.lock:
            if self.closed or self.process.poll() is not None:
                raise DiscError("La session Blu-ray est terminée.")
            self._touch()
            if self.pipe is None:
                try:
                    self.pipe = open(self.pipe_name, "r+b", buffering=0)
                except OSError:
                    if time.monotonic() - self.started > 12:
                        raise DiscError("Le moteur Blu-ray n’a pas démarré.")
                    return None, None
            if not self.ready:
                entries = self._command("get_property", "edition-list")
                if not entries:
                    if time.monotonic() - self.started > 18:
                        raise DiscError("Le disque ne répond pas. Pour le BD-J, vérifiez Java 64 bits sur le serveur.")
                    return None, None
                if not any(entry.get("title") == "Disc Menu" for entry in entries):
                    raise DiscError("Menu original indisponible. Pour le BD-J, vérifiez Java 64 bits sur le serveur.")
                for entry in entries:
                    match = re.search(r"\((\d{5})\.mpls\)$", entry.get("title", ""))
                    if match:
                        self.editions[entry["id"]] = int(match[1])
                self.ready = True
            active = self._command("get_property", "disc-menu-active") is True
            self.seen_menu |= active
            if action:
                self._command("discnav", action)
                self.selected |= action == "select" and active
            now = time.monotonic()
            if self.selected and self.seen_menu and not active:
                edition = self._command("get_property", "current-edition")
                title = self.titles.get(self.editions.get(edition))
                if title is not None:
                    position = self._command("get_property", "time-pos")
                    seconds = max(0.0, min(title.duration, float(position or 0)))
                    return None, (title, round(seconds * 1000))
            if now - self.last_frame >= 0.16:
                image = self.root / "frame.jpg"
                image.unlink(missing_ok=True)
                self._command("screenshot-to-file", str(image), "osd")
                if image.is_file() and image.stat().st_size < 512 * 1024:
                    self.frame = image.read_bytes()
                self.last_frame = now
            return self.frame, None


_lock = threading.Lock()
_active: MenuSession | None = None


def start_menu(engine: Path, path: str, disc: Disc, owner: tuple[str, str]) -> MenuSession:
    global _active
    with _lock:
        if _active is not None and not _active.closed:
            if _active.owner != owner:
                raise DiscError("Un autre lecteur utilise déjà le menu Blu-ray.")
            _active.close()
        _active = MenuSession(engine, path, disc, owner)
        return _active


def menu_session(session_id: str, owner: tuple[str, str]) -> MenuSession | None:
    with _lock:
        if _active is not None and _active.id == session_id and _active.owner == owner and not _active.closed:
            return _active
        return None


@atexit.register
def _close_menu():
    if _active is not None:
        _active.close()
