"""
Simple Windows GUI for the WhisprHome Parakeet bridge.

Starts the STT server as a child process (reliable on Windows), manages the
shared API key, and shows Tailscale connection details for the phone app.
"""

from __future__ import annotations

import os
import socket
import subprocess
import sys
import threading
import time
import tkinter as tk
import traceback
import urllib.error
import urllib.request
from pathlib import Path
from tkinter import messagebox, ttk

from config import CONFIG_PATH, app_dir, ensure_api_key, generate_api_key, save_config
from model_resolve import (
    SPOKENLY_MODEL_DIR,
    WHISPR_MODEL_DIR,
    download_parakeet_model,
    find_existing_model_dir,
    model_dir_ready,
)
from setup_blob import build_setup_blob

BRIDGE_DIR = app_dir()
LOG_PATH = BRIDGE_DIR / "bridge-gui.log"
DEFAULT_MODEL_DIR = SPOKENLY_MODEL_DIR
BIND_HOST = "0.0.0.0"
DEFAULT_PORT = 8787


def log(msg: str) -> None:
    line = f"{time.strftime('%Y-%m-%d %H:%M:%S')} {msg}\n"
    try:
        with LOG_PATH.open("a", encoding="utf-8") as fh:
            fh.write(line)
    except OSError:
        pass


def _pids_listening_on_port(port: int) -> set[int]:
    cmd = (
        f"Get-NetTCPConnection -LocalPort {int(port)} -State Listen "
        "-ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique"
    )
    completed = subprocess.run(
        ["powershell", "-NoProfile", "-Command", cmd],
        capture_output=True,
        text=True,
        check=False,
    )
    pids: set[int] = set()
    for token in (completed.stdout or "").split():
        if token.strip().isdigit():
            pid = int(token.strip())
            if pid > 0:
                pids.add(pid)
    return pids


def free_port(port: int, *, exclude_pids: set[int] | None = None) -> list[int]:
    exclude = set(exclude_pids or ())
    exclude.add(os.getpid())
    killed: list[int] = []
    for pid in sorted(_pids_listening_on_port(port)):
        if pid in exclude:
            continue
        result = subprocess.run(
            ["taskkill", "/PID", str(pid), "/T", "/F"],
            capture_output=True,
            text=True,
            check=False,
        )
        if result.returncode == 0:
            killed.append(pid)
            log(f"killed pid {pid} on port {port}")
    if killed:
        time.sleep(0.8)
    return killed


def detect_tailscale_ip() -> str:
    try:
        completed = subprocess.run(
            ["tailscale", "ip", "-4"],
            capture_output=True,
            text=True,
            check=False,
            timeout=3,
        )
        for line in (completed.stdout or "").splitlines():
            line = line.strip()
            if line.startswith("100."):
                return line
    except (FileNotFoundError, subprocess.TimeoutExpired, OSError):
        pass
    return ""


def detect_tailscale_hostname() -> str:
    try:
        completed = subprocess.run(
            ["tailscale", "status", "--json"],
            capture_output=True,
            text=True,
            check=False,
            timeout=3,
        )
        if completed.returncode == 0 and completed.stdout:
            import json

            data = json.loads(completed.stdout)
            self_node = data.get("Self") or {}
            dns = (self_node.get("DNSName") or "").rstrip(".")
            if dns:
                return dns
            host = self_node.get("HostName") or ""
            if host:
                return host
    except (FileNotFoundError, subprocess.TimeoutExpired, OSError, ValueError):
        pass
    return ""


def port_is_free(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(0.5)
        return sock.connect_ex(("127.0.0.1", port)) != 0


def health_payload(port: int) -> dict | None:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/health", timeout=2) as resp:
            import json

            return json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, OSError, ValueError):
        return None


def venv_python() -> Path:
    win = BRIDGE_DIR / ".venv" / "Scripts" / "python.exe"
    if win.exists():
        return win
    return Path(sys.executable)


def server_command() -> list[str]:
    """Launch the STT server — same exe in --server mode when packaged."""
    if getattr(sys, "frozen", False):
        return [sys.executable, "--server"]
    return [str(venv_python()), str(BRIDGE_DIR / "server.py")]


class BridgeGui:
    def __init__(self) -> None:
        self.root = tk.Tk()
        self.root.title("WhisprHome Bridge")
        self.root.minsize(560, 520)
        self.root.geometry("640x560")

        self.cfg = ensure_api_key()
        self.proc: subprocess.Popen | None = None
        self._want_running = False
        self._download_busy = False

        configured = str(self.cfg.get("parakeet_model_dir") or "").strip()
        existing = find_existing_model_dir(configured)
        model_default = str(existing or configured or DEFAULT_MODEL_DIR)

        self.status_var = tk.StringVar(value="Stopped")
        self.port_var = tk.StringVar(value=str(self.cfg.get("port") or DEFAULT_PORT))
        self.api_key_var = tk.StringVar(value=str(self.cfg.get("api_key") or ""))
        self.require_key_var = tk.BooleanVar(value=bool(self.cfg.get("require_api_key", True)))
        self.model_dir_var = tk.StringVar(value=model_default)
        self.phone_url_var = tk.StringVar(value="")
        self.https_hint_var = tk.StringVar(value="")
        self.tailscale_var = tk.StringVar(value="")
        self.model_status_var = tk.StringVar(value="")

        self._build()
        self._refresh_network_labels()
        self._refresh_model_status()
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self.root.after(400, self._poll_status)
        log("GUI opened")

    def _build(self) -> None:
        pad = {"padx": 12, "pady": 6}
        frame = ttk.Frame(self.root, padding=12)
        frame.pack(fill=tk.BOTH, expand=True)

        ttk.Label(frame, text="WhisprHome Bridge", font=("Segoe UI", 16, "bold")).pack(anchor="w")
        ttk.Label(
            frame,
            text="Starts Parakeet on this PC. Phone connects over Tailscale — copy phone setup into the app.",
            wraplength=580,
        ).pack(anchor="w", pady=(0, 8))

        status_row = ttk.Frame(frame)
        status_row.pack(fill=tk.X, **pad)
        ttk.Label(status_row, text="Status:").pack(side=tk.LEFT)
        ttk.Label(status_row, textvariable=self.status_var, wraplength=500).pack(
            side=tk.LEFT,
            padx=(8, 0),
        )

        form = ttk.Frame(frame)
        form.pack(fill=tk.X, **pad)

        ttk.Label(form, text="Port").grid(row=0, column=0, sticky="w", pady=4)
        ttk.Entry(form, textvariable=self.port_var, width=10).grid(row=0, column=1, sticky="w", pady=4)

        ttk.Label(form, text="Bridge API key").grid(row=1, column=0, sticky="w", pady=4)
        key_row = ttk.Frame(form)
        key_row.grid(row=1, column=1, sticky="ew", pady=4)
        self.api_entry = ttk.Entry(key_row, textvariable=self.api_key_var, show="•")
        self.api_entry.pack(side=tk.LEFT, fill=tk.X, expand=True)
        ttk.Button(key_row, text="Show", width=6, command=self._toggle_key_visibility).pack(
            side=tk.LEFT,
            padx=(6, 0),
        )

        ttk.Checkbutton(
            form,
            text="Require API key (recommended)",
            variable=self.require_key_var,
        ).grid(row=2, column=1, sticky="w", pady=4)

        ttk.Label(form, text="Model folder").grid(row=3, column=0, sticky="nw", pady=4)
        model_row = ttk.Frame(form)
        model_row.grid(row=3, column=1, sticky="ew", pady=4)
        ttk.Entry(model_row, textvariable=self.model_dir_var).pack(side=tk.LEFT, fill=tk.X, expand=True)
        ttk.Button(model_row, text="Download", width=10, command=self.download_model).pack(
            side=tk.LEFT,
            padx=(6, 0),
        )

        ttk.Label(form, textvariable=self.model_status_var, wraplength=460).grid(
            row=4,
            column=1,
            sticky="w",
            pady=(0, 4),
        )

        ttk.Label(form, text="This PC (Tailscale)").grid(row=5, column=0, sticky="w", pady=4)
        ttk.Label(form, textvariable=self.tailscale_var).grid(row=5, column=1, sticky="w", pady=4)

        ttk.Label(form, text="URL for phone").grid(row=6, column=0, sticky="w", pady=4)
        url_row = ttk.Frame(form)
        url_row.grid(row=6, column=1, sticky="ew", pady=4)
        ttk.Entry(url_row, textvariable=self.phone_url_var).pack(side=tk.LEFT, fill=tk.X, expand=True)
        ttk.Button(url_row, text="Copy", width=6, command=self.copy_phone_url).pack(
            side=tk.LEFT,
            padx=(6, 0),
        )

        ttk.Label(form, textvariable=self.https_hint_var, wraplength=460).grid(
            row=7,
            column=1,
            sticky="w",
            pady=(0, 4),
        )

        form.columnconfigure(1, weight=1)

        btns = ttk.Frame(frame)
        btns.pack(fill=tk.X, **pad)
        self.start_btn = ttk.Button(btns, text="Start server", command=self.start_server)
        self.start_btn.pack(side=tk.LEFT)
        self.stop_btn = ttk.Button(btns, text="Stop", command=self.stop_server, state=tk.DISABLED)
        self.stop_btn.pack(side=tk.LEFT, padx=(8, 0))
        ttk.Button(btns, text="Save settings", command=self.save_settings).pack(side=tk.LEFT, padx=(8, 0))
        ttk.Button(btns, text="Generate key", command=self.generate_key).pack(side=tk.LEFT, padx=(8, 0))
        ttk.Button(btns, text="Copy phone setup", command=self.copy_phone_setup).pack(
            side=tk.LEFT,
            padx=(8, 0),
        )
        ttk.Button(btns, text="Open log", command=self.open_log).pack(side=tk.LEFT, padx=(8, 0))

        help_text = (
            "1. Click Start server (wait until status says Running)\n"
            "2. Click Copy phone setup → in the Android app tap Paste setup\n"
            "3. Prefer the http://100.x.y.z URL unless you configured Tailscale Serve/HTTPS\n"
            "4. No Spokenly? Click Download model (one-time ~700MB from Hugging Face)\n"
            f"5. If start fails, click Open log — {LOG_PATH.name}"
        )
        ttk.Label(frame, text=help_text, justify=tk.LEFT).pack(anchor="w", padx=12, pady=12)

    def _toggle_key_visibility(self) -> None:
        self.api_entry.configure(show="" if self.api_entry.cget("show") else "•")

    def open_log(self) -> None:
        LOG_PATH.touch(exist_ok=True)
        os.startfile(LOG_PATH)  # type: ignore[attr-defined]

    def _refresh_model_status(self) -> None:
        path = Path(self.model_dir_var.get().strip() or str(DEFAULT_MODEL_DIR))
        if model_dir_ready(path):
            self.model_status_var.set(f"Model ready · {path}")
        elif model_dir_ready(SPOKENLY_MODEL_DIR):
            self.model_status_var.set(f"Spokenly model found · {SPOKENLY_MODEL_DIR}")
        elif model_dir_ready(WHISPR_MODEL_DIR):
            self.model_status_var.set(f"Downloaded model found · {WHISPR_MODEL_DIR}")
        else:
            self.model_status_var.set(
                "Model not found — click Download (or install Spokenly Parakeet).",
            )

    def _refresh_network_labels(self) -> None:
        port = self.port_var.get().strip() or str(DEFAULT_PORT)
        ts_ip = detect_tailscale_ip()
        ts_host = detect_tailscale_hostname()
        if ts_ip and ts_host:
            self.tailscale_var.set(f"{ts_host}  ·  {ts_ip}")
        elif ts_ip:
            self.tailscale_var.set(ts_ip)
        elif ts_host:
            self.tailscale_var.set(ts_host)
        else:
            self.tailscale_var.set("Tailscale not detected — is it running?")

        # Prefer plain HTTP Tailscale IP — works without Serve/HTTPS.
        if ts_ip:
            self.phone_url_var.set(f"http://{ts_ip}:{port}")
        elif ts_host and "." in ts_host:
            self.phone_url_var.set(f"https://{ts_host}")
        else:
            self.phone_url_var.set(f"http://127.0.0.1:{port}")

        if ts_host and "." in ts_host:
            self.https_hint_var.set(
                f"Optional HTTPS (only if Tailscale Serve is set up): https://{ts_host}",
            )
        else:
            self.https_hint_var.set("")

    def _read_form(self) -> dict:
        try:
            port = int(self.port_var.get().strip())
        except ValueError as exc:
            raise ValueError("Port must be a number") from exc
        return {
            "host": BIND_HOST,
            "port": port,
            "api_key": self.api_key_var.get().strip(),
            "require_api_key": bool(self.require_key_var.get()),
            "parakeet_model_dir": self.model_dir_var.get().strip(),
        }

    def save_settings(self) -> None:
        try:
            data = self._read_form()
            if data["require_api_key"] and not data["api_key"]:
                data["api_key"] = generate_api_key()
                self.api_key_var.set(data["api_key"])
            save_config(data)
            self.cfg = data
            self._refresh_network_labels()
            self._refresh_model_status()
            messagebox.showinfo("Saved", f"Settings written to:\n{CONFIG_PATH}")
        except Exception as exc:  # noqa: BLE001
            messagebox.showerror("Save failed", str(exc))

    def generate_key(self) -> None:
        self.api_key_var.set(generate_api_key())
        self.require_key_var.set(True)

    def copy_phone_url(self) -> None:
        url = self.phone_url_var.get().strip()
        if not url:
            return
        self.root.clipboard_clear()
        self.root.clipboard_append(url)
        messagebox.showinfo("Copied", "Phone URL copied to clipboard.")

    def copy_phone_setup(self) -> None:
        self._refresh_network_labels()
        url = self.phone_url_var.get().strip()
        key = self.api_key_var.get().strip()
        if not url:
            messagebox.showwarning("Missing URL", "No phone URL to copy yet.")
            return
        if not key:
            key = generate_api_key()
            self.api_key_var.set(key)
            self.require_key_var.set(True)
        blob = build_setup_blob(url, key)
        self.root.clipboard_clear()
        self.root.clipboard_append(blob)
        messagebox.showinfo(
            "Copied phone setup",
            "Paste this in the Android app with Paste setup.\n\nIncludes server URL + Bridge API key.",
        )

    def download_model(self) -> None:
        if self._download_busy:
            return
        existing = find_existing_model_dir(self.model_dir_var.get())
        if existing is not None:
            self.model_dir_var.set(str(existing))
            self._refresh_model_status()
            messagebox.showinfo("Model ready", f"Already have a model at:\n{existing}")
            return

        self._download_busy = True
        self.model_status_var.set("Downloading Parakeet from Hugging Face (~700MB)…")
        self.root.update_idletasks()

        def work() -> None:
            try:

                def progress(msg: str) -> None:
                    self.root.after(0, lambda: self.model_status_var.set(msg))

                path = download_parakeet_model(WHISPR_MODEL_DIR, progress_callback=progress)

                def done() -> None:
                    self.model_dir_var.set(str(path))
                    self._download_busy = False
                    self._refresh_model_status()
                    try:
                        data = self._read_form()
                        save_config(data)
                    except Exception:  # noqa: BLE001
                        pass
                    messagebox.showinfo("Download complete", f"Model saved to:\n{path}")

                self.root.after(0, done)
            except Exception as exc:  # noqa: BLE001
                log(f"download_model failed:\n{traceback.format_exc()}")

                def fail() -> None:
                    self._download_busy = False
                    self._refresh_model_status()
                    messagebox.showerror("Download failed", str(exc))

                self.root.after(0, fail)

        threading.Thread(target=work, daemon=True).start()

    def start_server(self) -> None:
        try:
            self._start_server_inner()
        except Exception as exc:  # noqa: BLE001
            log(f"start_server exception:\n{traceback.format_exc()}")
            self._want_running = False
            self.status_var.set(f"Failed: {exc}")
            messagebox.showerror("Cannot start", str(exc))

    def _start_server_inner(self) -> None:
        log("Start server clicked")
        self._want_running = True
        self.status_var.set("Starting…")
        self.start_btn.configure(state=tk.DISABLED)
        self.stop_btn.configure(state=tk.NORMAL)
        self.root.update_idletasks()

        data = self._read_form()
        if data["require_api_key"] and not data["api_key"]:
            data["api_key"] = generate_api_key()
            self.api_key_var.set(data["api_key"])

        # Prefer an existing Spokenly/download path if the typed folder isn't ready yet.
        found = find_existing_model_dir(data["parakeet_model_dir"])
        if found is not None:
            data["parakeet_model_dir"] = str(found)
            self.model_dir_var.set(str(found))
        elif not model_dir_ready(Path(data["parakeet_model_dir"])):
            # Server can auto-download; point at WhisprHome cache so the path is writable.
            data["parakeet_model_dir"] = str(WHISPR_MODEL_DIR)
            self.model_dir_var.set(str(WHISPR_MODEL_DIR))

        save_config(data)
        self.cfg = data
        self._refresh_network_labels()
        self._refresh_model_status()
        port = int(data["port"])

        self._terminate_child()
        if not port_is_free(port):
            self.status_var.set(f"Freeing port {port}…")
            self.root.update_idletasks()
            free_port(port)
            if not port_is_free(port):
                time.sleep(0.5)
                free_port(port)
            if not port_is_free(port):
                self._want_running = False
                self.start_btn.configure(state=tk.NORMAL)
                self.stop_btn.configure(state=tk.DISABLED)
                raise RuntimeError(f"Could not free port {port}")

        log_file = LOG_PATH.open("a", encoding="utf-8")
        creationflags = 0
        if sys.platform == "win32":
            creationflags = subprocess.CREATE_NO_WINDOW  # type: ignore[attr-defined]

        env = os.environ.copy()
        env["WHISPR_HOST"] = BIND_HOST
        env["WHISPR_PORT"] = str(port)
        env["WHISPR_API_KEY"] = str(data["api_key"])
        if data["parakeet_model_dir"]:
            env["PARAKEET_MODEL_DIR"] = str(data["parakeet_model_dir"])

        cmd = server_command()
        log(f"launching: {cmd}")
        self.proc = subprocess.Popen(
            cmd,
            cwd=str(BRIDGE_DIR),
            env=env,
            stdout=log_file,
            stderr=subprocess.STDOUT,
            creationflags=creationflags,
        )
        log(f"child pid {self.proc.pid}")
        self.status_var.set(f"Starting (pid {self.proc.pid})…")
        self.root.after(2000, lambda: self._verify_started(port, self.proc.pid if self.proc else 0))

    def _verify_started(self, port: int, pid: int) -> None:
        if not self._want_running:
            return
        payload = health_payload(port)
        if payload:
            ready = bool(payload.get("ready"))
            self.status_var.set("Running · Parakeet ready" if ready else "Running · loading model…")
            log(f"health ok ready={ready}")
            return
        if self.proc and self.proc.poll() is None:
            self.status_var.set("Starting · waiting for health…")
            self.root.after(2000, lambda: self._verify_started(port, pid))
            return
        code = self.proc.returncode if self.proc else "unknown"
        self._want_running = False
        self.status_var.set(f"Failed to start (exit {code})")
        log(f"child exited before healthy, code={code}")
        self.start_btn.configure(state=tk.NORMAL)
        self.stop_btn.configure(state=tk.DISABLED)
        messagebox.showerror(
            "Server failed to start",
            f"The bridge process exited (code {code}).\n\nClick Open log for details.",
        )

    def _terminate_child(self) -> None:
        if self.proc is None:
            return
        if self.proc.poll() is None:
            log(f"terminating child pid {self.proc.pid}")
            try:
                if sys.platform == "win32":
                    subprocess.run(
                        ["taskkill", "/PID", str(self.proc.pid), "/T", "/F"],
                        capture_output=True,
                        check=False,
                    )
                else:
                    self.proc.terminate()
            except OSError as exc:
                log(f"terminate error: {exc}")
        self.proc = None

    def stop_server(self) -> None:
        log("Stop clicked")
        self._want_running = False
        self.status_var.set("Stopping…")
        self._terminate_child()
        try:
            port = int(self.port_var.get().strip() or DEFAULT_PORT)
        except ValueError:
            port = DEFAULT_PORT
        free_port(port)
        self.status_var.set("Stopped")
        self.start_btn.configure(state=tk.NORMAL)
        self.stop_btn.configure(state=tk.DISABLED)

    def _poll_status(self) -> None:
        try:
            port = int(self.port_var.get().strip() or DEFAULT_PORT)
        except ValueError:
            port = DEFAULT_PORT

        payload = health_payload(port)
        child_alive = self.proc is not None and self.proc.poll() is None

        if payload:
            ready = bool(payload.get("ready"))
            err = payload.get("error")
            if ready:
                self.status_var.set("Running · Parakeet ready")
            elif err:
                self.status_var.set(f"Running · model error: {err}")
            else:
                self.status_var.set("Running · loading model…")
            self.start_btn.configure(state=tk.DISABLED)
            self.stop_btn.configure(state=tk.NORMAL)
        elif self._want_running and child_alive:
            if not str(self.status_var.get()).startswith("Starting"):
                self.status_var.set("Starting…")
            self.start_btn.configure(state=tk.DISABLED)
            self.stop_btn.configure(state=tk.NORMAL)
        elif self._want_running and not child_alive:
            code = self.proc.returncode if self.proc else "?"
            self.status_var.set(f"Stopped · process exited ({code})")
            self._want_running = False
            self.start_btn.configure(state=tk.NORMAL)
            self.stop_btn.configure(state=tk.DISABLED)
            self.proc = None
        else:
            if not str(self.status_var.get()).startswith("Failed"):
                self.status_var.set("Stopped")
            self.start_btn.configure(state=tk.NORMAL)
            self.stop_btn.configure(state=tk.DISABLED)

        self.root.after(1000, self._poll_status)

    def _on_close(self) -> None:
        log("GUI closing")
        self._want_running = False
        self._terminate_child()
        self.root.destroy()

    def run(self) -> None:
        self.root.mainloop()


def main() -> None:
    if "--server" in sys.argv:
        from server import main as server_main

        server_main()
        return
    BridgeGui().run()


if __name__ == "__main__":
    main()
