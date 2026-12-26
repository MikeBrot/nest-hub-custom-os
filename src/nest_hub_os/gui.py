"""Tkinter Desktop GUI for Nest Hub Custom OS (Software-Modus: DashHub / Python-Cast)."""

from __future__ import annotations

import queue
import threading
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk

from . import REPO_URL, __version__
from .cast_manager import CastDeviceInfo, NestHubCastManager
from .config import AppConfig
from .dashhub_server import DashHubServer
from .logger import DebugLogger, DebugLogTailer
from .script_runner import OmachiScriptRunner
from .updater import GitHubSelfUpdater, UpdateCheckResult

PALETTE = {
    "bg": "#0d1117",
    "panel": "#161b22",
    "surface": "#1f2633",
    "border": "#30363d",
    "fg": "#e6edf3",
    "muted": "#8b949e",
    "accent": "#58a6ff",
    "ok": "#3fb950",
    "warn": "#d29922",
    "err": "#f85149",
    "cmd": "#79c0ff",
}


class NestHubDesktopApp:
    """Main desktop GUI window integrating Cast, DashHub, OMACHI script, self-update, and debug.log."""

    def __init__(
        self,
        root: tk.Tk,
        app_root: Path,
        skip_startup_update: bool = False,
    ) -> None:
        self.root = root
        self.app_root = app_root.resolve()
        self.config_path = self.app_root / "settings.json"
        self.config = AppConfig.load(self.config_path)
        self.skip_startup_update = skip_startup_update

        self.logger = DebugLogger(self.app_root / self.config.log_file)
        self.updater = GitHubSelfUpdater(
            app_root=self.app_root,
            logger=self.logger,
            repo_owner=self.config.repo_owner,
            repo_name=self.config.repo_name,
            branch=self.config.repo_branch,
        )
        self.dashhub = DashHubServer(logger=self.logger, port=self.config.dashhub_port)
        self.dashhub.configure(
            title=self.config.dashhub_title,
            iframe_url=self.config.dashhub_iframe_url,
            refresh_seconds=self.config.dashhub_refresh_seconds,
        )
        self.cast_manager = NestHubCastManager(logger=self.logger)
        self.script_runner = OmachiScriptRunner(app_root=self.app_root, logger=self.logger)

        self._log_queue: queue.Queue[str] = queue.Queue()
        self._discovered_devices: list[CastDeviceInfo] = []
        self._muted = False
        self._closing = False

        self._configure_window()
        self._configure_styles()
        self._build_layout()

        # Connect live log feed + external debug.log tailer.
        self._load_existing_log()
        self.logger.subscribe(self._enqueue_log_line)
        self._log_tailer = DebugLogTailer(self.logger, self._enqueue_log_line)
        self._log_tailer.start()

        self.logger.log(
            f"Nest Hub Custom OS v{__version__} gestartet (Modus: Software-Modus DashHub/Python-Cast).",
            level="INFO",
            source="GUI",
        )

        self.root.after(100, self._drain_log_queue)
        if self.config.auto_update_on_start and not self.skip_startup_update:
            self.root.after(300, lambda: self._run_update_task(apply_automatically=True))

    def _configure_window(self) -> None:
        self.root.title(f"Nest Hub Custom OS v{__version__} — Software-Modus (DashHub / Python-Cast)")
        self.root.geometry("1120x780")
        self.root.minsize(920, 640)
        self.root.configure(bg=PALETTE["bg"])
        self.root.protocol("WM_DELETE_WINDOW", self.on_close)

    def _configure_styles(self) -> None:
        style = ttk.Style(self.root)
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass

        style.configure(".", background=PALETTE["bg"], foreground=PALETTE["fg"], font=("Sans", 10))
        style.configure("TFrame", background=PALETTE["bg"])
        style.configure("Card.TFrame", background=PALETTE["panel"])
        style.configure("TLabel", background=PALETTE["bg"], foreground=PALETTE["fg"])
        style.configure("Card.TLabel", background=PALETTE["panel"], foreground=PALETTE["fg"])
        style.configure("Muted.TLabel", background=PALETTE["panel"], foreground=PALETTE["muted"])
        style.configure("Title.TLabel", background=PALETTE["panel"], foreground=PALETTE["fg"], font=("Sans", 14, "bold"))
        style.configure("Accent.TLabel", background=PALETTE["panel"], foreground=PALETTE["accent"], font=("Sans", 10, "bold"))
        style.configure("TLabelframe", background=PALETTE["panel"], foreground=PALETTE["accent"], bordercolor=PALETTE["border"])
        style.configure("TLabelframe.Label", background=PALETTE["panel"], foreground=PALETTE["accent"], font=("Sans", 10, "bold"))
        style.configure("TNotebook", background=PALETTE["bg"], borderwidth=0)
        style.configure("TNotebook.Tab", background=PALETTE["surface"], foreground=PALETTE["fg"], padding=(14, 7))
        style.map("TNotebook.Tab", background=[("selected", PALETTE["panel"])], foreground=[("selected", PALETTE["accent"])])
        style.configure("TButton", background=PALETTE["surface"], foreground=PALETTE["fg"], bordercolor=PALETTE["border"], padding=(10, 5))
        style.map("TButton", background=[("active", "#2b3547")])
        style.configure("Primary.TButton", background="#1f6feb", foreground="#ffffff", padding=(12, 6))
        style.map("Primary.TButton", background=[("active", "#388bfd")])
        style.configure("TEntry", fieldbackground=PALETTE["surface"], foreground=PALETTE["fg"], insertcolor=PALETTE["fg"])
        style.configure("TCombobox", fieldbackground=PALETTE["surface"], foreground=PALETTE["fg"])
        style.configure("TCheckbutton", background=PALETTE["panel"], foreground=PALETTE["fg"])
        style.configure("TRadiobutton", background=PALETTE["panel"], foreground=PALETTE["fg"])
        style.configure("Treeview", background=PALETTE["surface"], fieldbackground=PALETTE["surface"], foreground=PALETTE["fg"], rowheight=24)
        style.configure("Treeview.Heading", background=PALETTE["panel"], foreground=PALETTE["accent"])

    def _build_layout(self) -> None:
        # Top Header Bar
        header = ttk.Frame(self.root, style="Card.TFrame", padding=(14, 10))
        header.pack(fill="x", padx=10, pady=(10, 6))

        left_hdr = ttk.Frame(header, style="Card.TFrame")
        left_hdr.pack(side="left", fill="x", expand=True)
        ttk.Label(
            left_hdr,
            text="Google Nest Hub (2. Gen.) — Nest Hub Custom OS",
            style="Title.TLabel",
        ).pack(anchor="w")
        ttk.Label(
            left_hdr,
            text="Aktiver Modus: Software-Modus (DashHub / Python-Cast)  |  Repo: MikeBrot/nest-hub-custom-os (main)",
            style="Muted.TLabel",
        ).pack(anchor="w", pady=(2, 0))

        right_hdr = ttk.Frame(header, style="Card.TFrame")
        right_hdr.pack(side="right")
        self.update_badge_var = tk.StringVar(value="Update: Bereit")
        self.update_badge = ttk.Label(right_hdr, textvariable=self.update_badge_var, style="Accent.TLabel")
        self.update_badge.pack(side="left", padx=(0, 10))
        ttk.Button(
            right_hdr,
            text="GitHub-Update prüfen",
            command=lambda: self._run_update_task(apply_automatically=True),
        ).pack(side="left")

        # Main vertical split: Controls (top) + Live debug.log (bottom)
        paned = ttk.PanedWindow(self.root, orient="vertical")
        paned.pack(fill="both", expand=True, padx=10, pady=(0, 10))

        top_container = ttk.Frame(paned)
        paned.add(top_container, weight=3)

        self.notebook = ttk.Notebook(top_container)
        self.notebook.pack(fill="both", expand=True)

        self._build_software_mode_tab()
        self._build_omachi_script_tab()
        self._build_updater_tab()

        # Bottom Live debug.log Panel
        log_panel = ttk.LabelFrame(
            paned,
            text=f"Live-Konsole & OMACHI-Linux-Log ({self.config.log_file})",
            padding=8,
        )
        paned.add(log_panel, weight=2)
        self._build_log_panel(log_panel)

    def _build_software_mode_tab(self) -> None:
        tab = ttk.Frame(self.notebook, style="Card.TFrame", padding=10)
        self.notebook.add(tab, text="Software-Modus (DashHub / Python-Cast)")

        # Mode selection banner
        mode_bar = ttk.Frame(tab, style="Card.TFrame")
        mode_bar.pack(fill="x", pady=(0, 8))
        self.mode_var = tk.StringVar(value="software_dashhub")
        ttk.Label(mode_bar, text="Modus-Auswahl:", style="Accent.TLabel").pack(side="left", padx=(0, 10))
        ttk.Radiobutton(
            mode_bar,
            text="Software-Modus (DashHub / Python-Cast via pychromecast)",
            variable=self.mode_var,
            value="software_dashhub",
        ).pack(side="left")

        self.conn_status_var = tk.StringVar(value="Status: Nicht verbunden")
        ttk.Label(mode_bar, textvariable=self.conn_status_var, style="Accent.TLabel").pack(side="right")

        columns = ttk.Frame(tab, style="Card.TFrame")
        columns.pack(fill="both", expand=True)
        columns.columnconfigure(0, weight=1)
        columns.columnconfigure(1, weight=1)
        columns.rowconfigure(0, weight=1)

        # Left column: Discovery & Connection
        dev_frame = ttk.LabelFrame(columns, text="1. Nest Hub (2. Gen.) erkennen & verbinden", padding=8)
        dev_frame.grid(row=0, column=0, sticky="nsew", padx=(0, 6))

        btn_row = ttk.Frame(dev_frame, style="Card.TFrame")
        btn_row.pack(fill="x", pady=(0, 6))
        self.scan_btn = ttk.Button(
            btn_row,
            text="Netzwerk scannen (mDNS)",
            style="Primary.TButton",
            command=self._on_scan_devices,
        )
        self.scan_btn.pack(side="left")
        ttk.Button(btn_row, text="Status abrufen", command=self._on_refresh_cast_status).pack(side="left", padx=6)

        self.device_tree = ttk.Treeview(
            dev_frame,
            columns=("name", "model", "host", "hub"),
            show="headings",
            height=6,
        )
        self.device_tree.heading("name", text="Name")
        self.device_tree.heading("model", text="Modell")
        self.device_tree.heading("host", text="IP:Port")
        self.device_tree.heading("hub", text="Nest Hub")
        self.device_tree.column("name", width=150)
        self.device_tree.column("model", width=130)
        self.device_tree.column("host", width=120)
        self.device_tree.column("hub", width=70, anchor="center")
        self.device_tree.pack(fill="both", expand=True, pady=(0, 8))
        self.device_tree.bind("<<TreeviewSelect>>", self._on_device_selected)

        manual_row = ttk.Frame(dev_frame, style="Card.TFrame")
        manual_row.pack(fill="x", pady=(0, 6))
        ttk.Label(manual_row, text="Host/IP:", style="Card.TLabel").pack(side="left")
        self.host_var = tk.StringVar(value=self.config.last_device_host)
        ttk.Entry(manual_row, textvariable=self.host_var, width=18).pack(side="left", padx=(4, 8))
        ttk.Label(manual_row, text="Port:", style="Card.TLabel").pack(side="left")
        self.port_var = tk.StringVar(value=str(self.config.last_device_port))
        ttk.Entry(manual_row, textvariable=self.port_var, width=6).pack(side="left", padx=(4, 8))
        ttk.Button(manual_row, text="Verbinden", style="Primary.TButton", command=self._on_connect_host).pack(side="left")
        ttk.Button(manual_row, text="Trennen", command=self._on_disconnect).pack(side="left", padx=(6, 0))

        # Volume & Quick Controls
        vol_row = ttk.Frame(dev_frame, style="Card.TFrame")
        vol_row.pack(fill="x", pady=(4, 0))
        ttk.Label(vol_row, text="Lautstärke:", style="Card.TLabel").pack(side="left")
        self.volume_var = tk.DoubleVar(value=0.5)
        ttk.Scale(
            vol_row,
            from_=0.0,
            to=1.0,
            variable=self.volume_var,
            orient="horizontal",
            command=lambda _v: None,
        ).pack(side="left", fill="x", expand=True, padx=6)
        ttk.Button(vol_row, text="Setzen", command=self._on_set_volume).pack(side="left")
        ttk.Button(vol_row, text="Mute", command=self._on_toggle_mute).pack(side="left", padx=(4, 0))
        ttk.Button(vol_row, text="App beenden", command=self._on_quit_app).pack(side="left", padx=(4, 0))

        # Right column: DashHub Server & Cast Action
        right_col = ttk.Frame(columns, style="Card.TFrame")
        right_col.grid(row=0, column=1, sticky="nsew", padx=(6, 0))

        srv_frame = ttk.LabelFrame(right_col, text="2. Lokaler DashHub-Webserver (1024×600)", padding=8)
        srv_frame.pack(fill="x", pady=(0, 8))

        r1 = ttk.Frame(srv_frame, style="Card.TFrame")
        r1.pack(fill="x", pady=2)
        ttk.Label(r1, text="Titel:", style="Card.TLabel", width=12).pack(side="left")
        self.dash_title_var = tk.StringVar(value=self.config.dashhub_title)
        ttk.Entry(r1, textvariable=self.dash_title_var).pack(side="left", fill="x", expand=True, padx=(0, 8))
        ttk.Label(r1, text="Port:", style="Card.TLabel").pack(side="left")
        self.dash_port_var = tk.StringVar(value=str(self.config.dashhub_port))
        ttk.Entry(r1, textvariable=self.dash_port_var, width=6).pack(side="left", padx=(4, 0))

        r2 = ttk.Frame(srv_frame, style="Card.TFrame")
        r2.pack(fill="x", pady=2)
        ttk.Label(r2, text="Iframe-URL:", style="Card.TLabel", width=12).pack(side="left")
        self.dash_iframe_var = tk.StringVar(value=self.config.dashhub_iframe_url)
        ttk.Entry(r2, textvariable=self.dash_iframe_var).pack(side="left", fill="x", expand=True)

        r3 = ttk.Frame(srv_frame, style="Card.TFrame")
        r3.pack(fill="x", pady=(6, 2))
        self.srv_toggle_btn = ttk.Button(
            r3,
            text="DashHub-Server starten",
            style="Primary.TButton",
            command=self._on_toggle_dashhub_server,
        )
        self.srv_toggle_btn.pack(side="left")
        self.srv_url_var = tk.StringVar(value="Server gestoppt")
        ttk.Label(r3, textvariable=self.srv_url_var, style="Muted.TLabel").pack(side="left", padx=10)

        cast_frame = ttk.LabelFrame(right_col, text="3. DashHub / URL via Python-Cast senden", padding=8)
        cast_frame.pack(fill="both", expand=True)

        c1 = ttk.Frame(cast_frame, style="Card.TFrame")
        c1.pack(fill="x", pady=2)
        ttk.Label(c1, text="Ziel-URL:", style="Card.TLabel", width=10).pack(side="left")
        self.cast_url_var = tk.StringVar(value=self.dashhub.lan_url)
        ttk.Entry(c1, textvariable=self.cast_url_var).pack(side="left", fill="x", expand=True)

        c2 = ttk.Frame(cast_frame, style="Card.TFrame")
        c2.pack(fill="x", pady=4)
        self.force_reload_var = tk.BooleanVar(value=True)
        ttk.Checkbutton(c2, text="Force-Reload", variable=self.force_reload_var).pack(side="left")
        self.keep_alive_var = tk.BooleanVar(value=self.config.keep_alive_enabled)
        ttk.Checkbutton(c2, text="Keep-Alive alle", variable=self.keep_alive_var).pack(side="left", padx=(10, 4))
        self.keep_alive_sec_var = tk.StringVar(value=str(self.config.keep_alive_interval_seconds))
        ttk.Entry(c2, textvariable=self.keep_alive_sec_var, width=6).pack(side="left")
        ttk.Label(c2, text="Sek.", style="Card.TLabel").pack(side="left", padx=(4, 0))

        c3 = ttk.Frame(cast_frame, style="Card.TFrame")
        c3.pack(fill="x", pady=(6, 0))
        ttk.Button(
            c3,
            text="Auf Nest Hub casten (DashCast)",
            style="Primary.TButton",
            command=self._on_cast_url,
        ).pack(side="left")
        ttk.Button(c3, text="Keep-Alive stoppen", command=self._on_stop_keep_alive).pack(side="left", padx=6)

    def _build_omachi_script_tab(self) -> None:
        tab = ttk.Frame(self.notebook, style="Card.TFrame", padding=12)
        self.notebook.add(tab, text="OMACHI-Linux-Skript")

        ttk.Label(
            tab,
            text="OMACHI / Omarchy Linux Setup & Diagnose-Skript (scripts/omachi_linux_setup.sh)",
            style="Accent.TLabel",
        ).pack(anchor="w")
        ttk.Label(
            tab,
            text="Alle Terminal-Ausgaben werden live in debug.log geschrieben und unten in der GUI angezeigt. Jeder Schritt wird über den Exit-Code validiert.",
            style="Muted.TLabel",
        ).pack(anchor="w", pady=(2, 10))

        ctrl = ttk.Frame(tab, style="Card.TFrame")
        ctrl.pack(fill="x", pady=(0, 10))
        ttk.Label(ctrl, text="Aktion:", style="Card.TLabel").pack(side="left", padx=(0, 8))
        self.script_action_var = tk.StringVar(value="full")
        ttk.Combobox(
            ctrl,
            textvariable=self.script_action_var,
            values=list(OmachiScriptRunner.VALID_ACTIONS),
            state="readonly",
            width=20,
        ).pack(side="left", padx=(0, 10))

        self.run_script_btn = ttk.Button(
            ctrl,
            text="OMACHI-Skript ausführen",
            style="Primary.TButton",
            command=self._on_run_omachi_script,
        )
        self.run_script_btn.pack(side="left")
        ttk.Button(ctrl, text="Abbrechen", command=self._on_stop_omachi_script).pack(side="left", padx=6)

        self.script_rc_var = tk.StringVar(value="Letzter Rückgabewert: —")
        ttk.Label(ctrl, textvariable=self.script_rc_var, style="Accent.TLabel").pack(side="right")

        desc = (
            "Verfügbare Aktionen:\n"
            "• full            — Führt check → setup-venv → setup-avahi → diagnostics sequentiell mit RC-Prüfung aus\n"
            "• check           — Prüft Linux/Omarchy-System, python3, git, tkinter und pychromecast\n"
            "• setup-venv      — Erstellt .venv und installiert requirements.txt inkl. Import-Validierung\n"
            "• setup-avahi     — Prüft mDNS / avahi-daemon für zuverlässige Nest Hub Erkennung\n"
            "• install-desktop — Installiert ~/.local/share/applications/nest-hub-custom-os.desktop\n"
            "• diagnostics     — Erkennt LAN-IP, prüft mDNS und lokalen Git-Status"
        )
        ttk.Label(tab, text=desc, style="Card.TLabel", justify="left").pack(anchor="w", pady=4)

    def _build_updater_tab(self) -> None:
        tab = ttk.Frame(self.notebook, style="Card.TFrame", padding=12)
        self.notebook.add(tab, text="GitHub Selbst-Update")

        ttk.Label(tab, text="Automatisches GitHub Selbst-Update (Branch: main)", style="Accent.TLabel").pack(anchor="w")
        ttk.Label(tab, text=f"Repository: {REPO_URL}", style="Muted.TLabel").pack(anchor="w", pady=(2, 10))

        info = ttk.Frame(tab, style="Card.TFrame")
        info.pack(fill="x", pady=4)
        self.local_sha_var = tk.StringVar(value=f"Lokaler Commit: {self.updater.get_local_sha()[:12] or 'unbekannt'}")
        self.remote_sha_var = tk.StringVar(value="Remote Commit (main): noch nicht geprüft")
        self.update_detail_var = tk.StringVar(value="Status: Bereit")
        ttk.Label(info, textvariable=self.local_sha_var, style="Card.TLabel").pack(anchor="w", pady=2)
        ttk.Label(info, textvariable=self.remote_sha_var, style="Card.TLabel").pack(anchor="w", pady=2)
        ttk.Label(info, textvariable=self.update_detail_var, style="Accent.TLabel").pack(anchor="w", pady=4)

        opts = ttk.Frame(tab, style="Card.TFrame")
        opts.pack(fill="x", pady=6)
        self.auto_update_var = tk.BooleanVar(value=self.config.auto_update_on_start)
        ttk.Checkbutton(
            opts,
            text="Bei jedem Start automatisch auf GitHub (main) prüfen und Änderungen übernehmen",
            variable=self.auto_update_var,
            command=self._save_config,
        ).pack(anchor="w")
        self.auto_restart_var = tk.BooleanVar(value=self.config.auto_restart_after_update)
        ttk.Checkbutton(
            opts,
            text="Anwendung nach erfolgreichem Update automatisch neu starten",
            variable=self.auto_restart_var,
            command=self._save_config,
        ).pack(anchor="w", pady=(4, 0))

        btns = ttk.Frame(tab, style="Card.TFrame")
        btns.pack(fill="x", pady=10)
        ttk.Button(
            btns,
            text="Nur prüfen",
            command=lambda: self._run_update_task(apply_automatically=False),
        ).pack(side="left")
        ttk.Button(
            btns,
            text="Prüfen & Update anwenden",
            style="Primary.TButton",
            command=lambda: self._run_update_task(apply_automatically=True),
        ).pack(side="left", padx=8)
        ttk.Button(btns, text="App neu starten", command=self._on_restart_app).pack(side="left")

    def _build_log_panel(self, parent: ttk.LabelFrame) -> None:
        toolbar = ttk.Frame(parent, style="Card.TFrame")
        toolbar.pack(fill="x", pady=(0, 4))

        ttk.Label(
            toolbar,
            text=f"Datei: {self.logger.log_path}",
            style="Muted.TLabel",
        ).pack(side="left")

        self.auto_scroll_var = tk.BooleanVar(value=True)
        ttk.Checkbutton(toolbar, text="Auto-Scroll", variable=self.auto_scroll_var).pack(side="right")
        ttk.Button(toolbar, text="Log leeren", command=self._on_clear_log).pack(side="right", padx=(0, 6))
        ttk.Button(toolbar, text="Neu laden", command=self._load_existing_log).pack(side="right", padx=(0, 6))

        text_frame = ttk.Frame(parent, style="Card.TFrame")
        text_frame.pack(fill="both", expand=True)

        self.log_text = tk.Text(
            text_frame,
            bg="#090c10",
            fg=PALETTE["fg"],
            insertbackground=PALETTE["fg"],
            font=("Monospace", 9),
            wrap="none",
            state="disabled",
            relief="flat",
        )
        yscroll = ttk.Scrollbar(text_frame, orient="vertical", command=self.log_text.yview)
        xscroll = ttk.Scrollbar(text_frame, orient="horizontal", command=self.log_text.xview)
        self.log_text.configure(yscrollcommand=yscroll.set, xscrollcommand=xscroll.set)

        self.log_text.grid(row=0, column=0, sticky="nsew")
        yscroll.grid(row=0, column=1, sticky="ns")
        xscroll.grid(row=1, column=0, sticky="ew")
        text_frame.rowconfigure(0, weight=1)
        text_frame.columnconfigure(0, weight=1)

        self.log_text.tag_configure("ERROR", foreground=PALETTE["err"])
        self.log_text.tag_configure("WARN", foreground=PALETTE["warn"])
        self.log_text.tag_configure("CMD", foreground=PALETTE["cmd"])
        self.log_text.tag_configure("OK", foreground=PALETTE["ok"])

    # ---- Log Handling --------------------------------------------------------

    def _enqueue_log_line(self, line: str) -> None:
        self._log_queue.put(line)

    def _append_line_to_widget(self, line: str) -> None:
        tag = None
        if "[ERROR]" in line or "[FAIL]" in line:
            tag = "ERROR"
        elif "[WARN" in line:
            tag = "WARN"
        elif "[CMD" in line:
            tag = "CMD"
        elif "[OK]" in line:
            tag = "OK"

        self.log_text.configure(state="normal")
        if tag:
            self.log_text.insert("end", line + "\n", tag)
        else:
            self.log_text.insert("end", line + "\n")
        self.log_text.configure(state="disabled")
        if self.auto_scroll_var.get():
            self.log_text.see("end")

    def _load_existing_log(self) -> None:
        lines = self.logger.read_all(max_lines=1000)
        self.log_text.configure(state="normal")
        self.log_text.delete("1.0", "end")
        self.log_text.configure(state="disabled")
        for line in lines:
            self._append_line_to_widget(line)

    def _drain_log_queue(self) -> None:
        if self._closing:
            return
        processed = 0
        while processed < 200:
            try:
                line = self._log_queue.get_nowait()
            except queue.Empty:
                break
            self._append_line_to_widget(line)
            processed += 1
        self.root.after(100, self._drain_log_queue)

    def _on_clear_log(self) -> None:
        self.logger.clear()
        self.log_text.configure(state="normal")
        self.log_text.delete("1.0", "end")
        self.log_text.configure(state="disabled")
        self.logger.log("debug.log geleert.", level="INFO", source="GUI")

    # ---- Cast / DashHub Handlers --------------------------------------------

    def _on_scan_devices(self) -> None:
        self.scan_btn.configure(state="disabled")

        def _worker() -> None:
            try:
                devices = self.cast_manager.discover_devices(timeout=6.0)
                self.root.after(0, lambda: self._populate_devices(devices))
            except Exception as exc:
                self.logger.log(f"Fehler bei mDNS-Scan: {exc}", level="ERROR", source="CAST")
            finally:
                self.root.after(0, lambda: self.scan_btn.configure(state="normal"))

        threading.Thread(target=_worker, daemon=True).start()

    def _populate_devices(self, devices: list[CastDeviceInfo]) -> None:
        self._discovered_devices = devices
        for item in self.device_tree.get_children():
            self.device_tree.delete(item)
        for idx, dev in enumerate(devices):
            self.device_tree.insert(
                "",
                "end",
                iid=str(idx),
                values=(
                    dev.friendly_name,
                    dev.model_name,
                    f"{dev.host}:{dev.port}",
                    "Ja" if dev.is_nest_hub else "Cast",
                ),
            )

    def _on_device_selected(self, _event: tk.Event[tk.Misc]) -> None:
        sel = self.device_tree.selection()
        if not sel:
            return
        idx = int(sel[0])
        if 0 <= idx < len(self._discovered_devices):
            dev = self._discovered_devices[idx]
            self.host_var.set(dev.host)
            self.port_var.set(str(dev.port))

    def _on_connect_host(self) -> None:
        host = self.host_var.get().strip()
        try:
            port = int(self.port_var.get().strip() or "8009")
        except ValueError:
            messagebox.showerror("Ungültiger Port", "Bitte eine gültige Portnummer (z. B. 8009) angeben.")
            return

        selected_dev = next(
            (d for d in self._discovered_devices if d.host == host and d.port == port),
            None,
        )

        def _worker() -> None:
            try:
                self.cast_manager.connect_by_host(
                    host=host,
                    port=port,
                    device_uuid=selected_dev.device_uuid if selected_dev else None,
                    model_name=selected_dev.model_name if selected_dev else "Google Nest Hub",
                    friendly_name=selected_dev.friendly_name if selected_dev else None,
                )
                self.root.after(0, self._update_connection_ui)
            except Exception as exc:
                self.logger.log(f"Verbindung fehlgeschlagen: {exc}", level="ERROR", source="CAST")
                self.root.after(0, self._update_connection_ui)

        threading.Thread(target=_worker, daemon=True).start()

    def _on_disconnect(self) -> None:
        threading.Thread(
            target=lambda: (
                self.cast_manager.disconnect(),
                self.root.after(0, self._update_connection_ui),
            ),
            daemon=True,
        ).start()

    def _update_connection_ui(self) -> None:
        self.conn_status_var.set(f"Status: {self.cast_manager.connected_device_label}")
        self._save_config()

    def _on_refresh_cast_status(self) -> None:
        status = self.cast_manager.get_status()
        self.logger.log(f"Cast-Status: {status}", level="INFO", source="CAST")
        self._update_connection_ui()

    def _on_toggle_dashhub_server(self) -> None:
        if self.dashhub.is_running:
            self.dashhub.stop()
            self.srv_toggle_btn.configure(text="DashHub-Server starten")
            self.srv_url_var.set("Server gestoppt")
            return

        try:
            port = int(self.dash_port_var.get().strip() or "8765")
        except ValueError:
            messagebox.showerror("Ungültiger Port", "Bitte eine gültige DashHub-Portnummer angeben.")
            return

        self.dashhub.configure(
            title=self.dash_title_var.get().strip() or "Nest Hub DashHub",
            iframe_url=self.dash_iframe_var.get().strip(),
        )
        try:
            url = self.dashhub.start(port=port)
            self.srv_toggle_btn.configure(text="DashHub-Server stoppen")
            self.srv_url_var.set(url)
            self.cast_url_var.set(url)
            self._save_config()
        except OSError as exc:
            self.logger.log(f"DashHub-Server konnte nicht gestartet werden: {exc}", level="ERROR", source="DASHHUB")
            messagebox.showerror("Server-Fehler", str(exc))

    def _on_cast_url(self) -> None:
        url = self.cast_url_var.get().strip()
        force = self.force_reload_var.get()
        keep_alive = self.keep_alive_var.get()
        try:
            interval = int(self.keep_alive_sec_var.get().strip() or "480")
        except ValueError:
            interval = 480

        def _worker() -> None:
            try:
                self.cast_manager.cast_dashboard_url(url, force=force)
                if keep_alive:
                    self.cast_manager.start_keep_alive(url, interval_seconds=interval)
            except Exception as exc:
                self.logger.log(f"Cast fehlgeschlagen: {exc}", level="ERROR", source="CAST")

        threading.Thread(target=_worker, daemon=True).start()

    def _on_stop_keep_alive(self) -> None:
        self.cast_manager.stop_keep_alive()

    def _on_set_volume(self) -> None:
        level = self.volume_var.get()

        def _worker() -> None:
            try:
                self.cast_manager.set_volume(level)
            except Exception as exc:
                self.logger.log(f"Lautstärke-Fehler: {exc}", level="ERROR", source="CAST")

        threading.Thread(target=_worker, daemon=True).start()

    def _on_toggle_mute(self) -> None:
        self._muted = not self._muted

        def _worker() -> None:
            try:
                self.cast_manager.set_muted(self._muted)
            except Exception as exc:
                self.logger.log(f"Mute-Fehler: {exc}", level="ERROR", source="CAST")

        threading.Thread(target=_worker, daemon=True).start()

    def _on_quit_app(self) -> None:
        def _worker() -> None:
            try:
                self.cast_manager.quit_app()
            except Exception as exc:
                self.logger.log(f"Quit-Fehler: {exc}", level="ERROR", source="CAST")

        threading.Thread(target=_worker, daemon=True).start()

    # ---- OMACHI Script Handlers ---------------------------------------------

    def _on_run_omachi_script(self) -> None:
        action = self.script_action_var.get()
        if self.script_runner.is_running:
            messagebox.showinfo("Skript aktiv", "Das OMACHI-Linux-Skript läuft bereits.")
            return

        self.run_script_btn.configure(state="disabled")
        self.script_rc_var.set(f"Läuft: {action}...")

        def _done(rc: int) -> None:
            self.root.after(0, lambda: self._on_script_finished(action, rc))

        self.script_runner.run_async(action=action, on_complete=_done)

    def _on_script_finished(self, action: str, rc: int) -> None:
        self.run_script_btn.configure(state="normal")
        state = "OK" if rc == 0 else "FEHLER"
        self.script_rc_var.set(f"Letzter Rückgabewert ({action}): {rc} [{state}]")

    def _on_stop_omachi_script(self) -> None:
        self.script_runner.terminate()

    # ---- GitHub Self-Update Handlers ----------------------------------------

    def _run_update_task(self, apply_automatically: bool) -> None:
        self.update_badge_var.set("Update: Prüfe main...")

        def _worker() -> None:
            result = (
                self.updater.check_and_apply_on_startup()
                if apply_automatically
                else self.updater.check_for_updates()
            )
            self.root.after(0, lambda: self._on_update_result(result))

        threading.Thread(target=_worker, daemon=True).start()

    def _on_update_result(self, result: UpdateCheckResult) -> None:
        self.local_sha_var.set(f"Lokaler Commit: {result.local_sha[:12] or 'unbekannt'}")
        self.remote_sha_var.set(
            f"Remote Commit (main): {result.remote_sha[:12] or 'nicht erreichbar'}"
            + (f" — {result.remote_message}" if result.remote_message else "")
        )
        self.update_detail_var.set(f"Status ({result.status}): {result.detail}")

        badge_map = {
            "up_to_date": "Update: Aktuell ✓",
            "update_available": f"Update verfügbar ({result.commits_behind})",
            "updated": "Update angewendet ✓",
            "dirty": "Update: Lokale Änderungen",
            "error": "Update: Offline/Fehler",
        }
        self.update_badge_var.set(badge_map.get(result.status, f"Update: {result.status}"))

        if result.status == "updated" and self.auto_restart_var.get():
            self.logger.log("Starte Anwendung nach Update automatisch neu...", level="INFO", source="UPDATER")
            self._on_restart_app()

    def _on_restart_app(self) -> None:
        self._cleanup_resources()
        GitHubSelfUpdater.restart_application()

    # ---- Config & Shutdown ---------------------------------------------------

    def _save_config(self) -> None:
        self.config.auto_update_on_start = self.auto_update_var.get()
        self.config.auto_restart_after_update = self.auto_restart_var.get()
        self.config.dashhub_title = self.dash_title_var.get().strip() or "Nest Hub DashHub"
        self.config.dashhub_iframe_url = self.dash_iframe_var.get().strip()
        self.config.last_device_host = self.host_var.get().strip()
        try:
            self.config.last_device_port = int(self.port_var.get().strip() or "8009")
        except ValueError:
            pass
        try:
            self.config.dashhub_port = int(self.dash_port_var.get().strip() or "8765")
        except ValueError:
            pass
        self.config.keep_alive_enabled = self.keep_alive_var.get()
        try:
            self.config.keep_alive_interval_seconds = int(self.keep_alive_sec_var.get().strip() or "480")
        except ValueError:
            pass
        self.config.save(self.config_path)

    def _cleanup_resources(self) -> None:
        self._closing = True
        try:
            self._save_config()
        except Exception:
            pass
        self.script_runner.terminate()
        self.cast_manager.disconnect()
        self.dashhub.stop()
        self._log_tailer.stop()
        self.logger.unsubscribe(self._enqueue_log_line)

    def on_close(self) -> None:
        self._cleanup_resources()
        self.root.destroy()
