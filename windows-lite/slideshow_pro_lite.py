# -*- coding: utf-8 -*-
"""SlideShow Pro Lite — лёгкая автономная версия для Windows.
Стандартная библиотека Python (tkinter), без python-pptx и Pillow.
104 готовых слайда «Города России» + заметки уже внутри папки slides/.
"""
import ctypes
import json
import os
import random
import sys
import tkinter as tk
from tkinter import ttk, messagebox, filedialog

APP_NAME = "SlideShow Pro Lite"
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
SLIDES_DIR = os.path.join(BASE_DIR, "slides")
DECK_PATH = os.path.join(BASE_DIR, "deck.json")
CONFIG_PATH = os.path.join(BASE_DIR, "config_lite.json")

DEFAULT_CONFIG = {
    "theme": "dark",
    "stars_names": ["Мама", "Папа"],
    "stars_counts": {},
    "remember_slide": False,
    "haptics": False,
}


def load_json(path, fallback):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return fallback


def save_json(path, data):
    try:
        with open(path, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
    except Exception:
        pass


CONFIG = load_json(CONFIG_PATH, {})
CONFIG.update({k: v for k, v in DEFAULT_CONFIG.items() if k not in CONFIG})

THEMES = {
    "dark": dict(bg="#0b1224", panel="#132045", panel2="#1a2b58", fg="#f1f5ff",
                 muted="#a8b8dc", accent="#ffd166", accent2="#57d4f7", border="#2a3e70"),
    "light": dict(bg="#f4f7ff", panel="#ffffff", panel2="#e8effc", fg="#14203d",
                  muted="#5a6c93", accent="#d99a10", accent2="#0d8fc7", border="#cdd9f0"),
}


def get_monitor_rect(hwnd, primary=False):
    """Возвращает (x, y, w, h) монитора, на котором находится окно (или второго)."""
    try:
        user32 = ctypes.windll.user32
        user32.SetProcessDPIAware()
        MONITOR_DEFAULTTONEAREST = 2
        hmon = user32.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST)
        info = ctypes.create_string_buffer(40)
        ctypes.cast(info, ctypes.POINTER(ctypes.c_ulong * 10))[0]
        MONITORINFO_SIZE = 40
        ctypes.memset(info, 0, MONITORINFO_SIZE)
        ctypes.cast(info, ctypes.POINTER(ctypes.c_ulong))[0] = MONITORINFO_SIZE
        if user32.GetMonitorInfoA(hmon, info):
            vals = ctypes.cast(info, ctypes.POINTER(ctypes.c_long * 10))
            return (vals[4], vals[5], vals[6] - vals[4], vals[7] - vals[5])
    except Exception:
        pass
    return None


def list_monitors():
    """Возвращает список прямоугольников всех мониторов через EnumDisplayMonitors."""
    rects = []
    try:
        user32 = ctypes.windll.user32
        user32.SetProcessDPIAware()
        RECT = ctypes.Structure
        class R(ctypes.Structure):
            _fields_ = [("left", ctypes.c_long), ("top", ctypes.c_long),
                        ("right", ctypes.c_long), ("bottom", ctypes.c_long)]
        CB = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p, ctypes.POINTER(R), ctypes.c_void_p)

        def cb(hmon, hdc, lprc, data):
            r = lprc.contents
            rects.append((r.left, r.top, r.right - r.left, r.bottom - r.top))
            return True
        user32.EnumDisplayMonitors(None, None, CB(cb), 0)
    except Exception:
        pass
    return rects


def place_window_on_monitor(win, rect):
    try:
        hwnd = ctypes.windll.user32.GetAncestor(win.winfo_id(), 2)  # GA_ROOT
        x, y, w, h = rect
        ctypes.windll.user32.SetWindowPos(hwnd, -1, x, y, w, h, 0x0004)  # TOPMOST, no activate
    except Exception:
        pass


class Deck:
    def __init__(self):
        meta = load_json(DECK_PATH, {})
        self.name = meta.get("name", "Города России")
        self.titles = meta.get("titles", [])
        self.notes = meta.get("notes", [])
        files = sorted(f for f in os.listdir(SLIDES_DIR) if f.lower().endswith(".png")) if os.path.isdir(SLIDES_DIR) else []
        self.files = [os.path.join(SLIDES_DIR, f) for f in files]
        self.count = len(self.files)
        self._photos = {}

    def title(self, i):
        return self.titles[i] if i < len(self.titles) else f"Слайд {i + 1}"

    def note(self, i):
        return self.notes[i] if i < len(self.notes) else ""

    def photo(self, i, mode="preview"):
        key = (i, mode)
        if key in self._photos:
            return self._photos[key]
        path = self.files[i]
        try:
            if mode == "preview":
                img = tk.PhotoImage(file=path).subsample(4, 4)  # 320x180
            elif mode == "tv" and tk.TkVersion >= 8.6:
                img = tk.PhotoImage(file=path).zoom(3, 3).subsample(2, 2)  # 1920x1080
            else:
                img = tk.PhotoImage(file=path)
            self._photos[key] = img
            if len(self._photos) > 24:
                self._photos.pop(next(iter(self._photos)))
            return img
        except Exception:
            return None


class AudienceView(tk.Toplevel):
    """Внешний экран: только один текущий слайд, без рамок и кнопок."""
    def __init__(self, master, deck):
        super().__init__(master)
        self.deck = deck
        self.overrideredirect(True)
        self.configure(bg="black")
        self.canvas = tk.Canvas(self, bg="black", highlightthickness=0, bd=0)
        self.canvas.pack(fill="both", expand=True)
        self.canvas.bind("<Button-1>", lambda e: master.focus_force())
        self.mode = "normal"
        self.cur = None
        self.bind("<Escape>", lambda e: master.stop_show())
        self.bind("<Right>", lambda e: master.next_slide())
        self.bind("<Left>", lambda e: master.prev_slide())

    def show(self, index, mode="normal", frozen_index=None):
        self.mode = mode
        self.canvas.delete("all")
        w, h = max(1, self.winfo_width()), max(1, self.winfo_height())
        if mode == "black":
            self.canvas.configure(bg="black")
            return
        if mode == "white":
            self.canvas.configure(bg="white")
            return
        self.canvas.configure(bg="black")
        src = frozen_index if frozen_index is not None else index
        img = self.deck.photo(src, "tv")
        if img is not None:
            self.cur = img
            self.canvas.create_image(w // 2, h // 2, image=img, anchor="center")
        else:
            self.canvas.create_text(w // 2, h // 2, text=f"Слайд {src + 1}",
                                    fill="white", font=("Segoe UI", 36, "bold"))


class LiteApp:
    def __init__(self, root):
        self.root = root
        self.root.title(APP_NAME)
        self.deck = Deck()
        if self.deck.count == 0:
            messagebox.showerror(APP_NAME, "Не найдены слайды в папке slides/.\nПроверьте распаковку программы.")
            root.destroy()
            return
        self.index = 0
        self.blank = "normal"
        self.frozen = False
        self.frozen_index = 0
        self.timer_seconds = 0
        self.timer_running = False
        self.show_running = False
        self.audience = None
        self.stars_names = list(CONFIG.get("stars_names", DEFAULT_CONFIG["stars_names"]))
        self.stars_counts = dict(CONFIG.get("stars_counts", {}))
        for n in self.stars_names:
            self.stars_counts.setdefault(n, 0)
        self._build_ui()
        self._bind_keys()
        self.update_view()

    # ---------- UI ----------
    def _build_ui(self):
        t = THEMES.get(CONFIG.get("theme", "dark"), THEMES["dark"])
        self.theme = t
        r = self.root
        r.configure(bg=t["bg"])
        r.geometry("1200x780")
        r.minsize(900, 620)
        style = ttk.Style()
        try:
            style.theme_use("clam")
        except Exception:
            pass
        style.configure("TFrame", background=t["bg"])
        style.configure("Panel.TFrame", background=t["panel"], relief="flat")
        style.configure("TLabel", background=t["panel"], foreground=t["fg"], font=("Segoe UI", 10))
        style.configure("Muted.TLabel", background=t["panel"], foreground=t["muted"], font=("Segoe UI", 9))
        style.configure("Title.TLabel", background=t["panel"], foreground=t["accent"], font=("Segoe UI", 15, "bold"))
        style.configure("TButton", background=t["panel2"], foreground=t["fg"], font=("Segoe UI", 10, "bold"),
                        borderwidth=0, focuscolor=t["panel2"], padding=(10, 7))
        style.map("TButton", background=[("active", t["accent2"])])
        style.configure("TEntry", fieldbackground=t["bg"], foreground=t["fg"], insertcolor=t["fg"])

        top = tk.Frame(r, bg=t["panel"], height=56)
        top.pack(fill="x")
        top.pack_propagate(False)
        tk.Label(top, text="★ SlideShow Pro Lite", bg=t["panel"], fg=t["accent"],
                 font=("Segoe UI", 16, "bold")).pack(side="left", padx=16)
        self.lbl_status = tk.Label(top, text="Города России · 104 слайда · офлайн",
                                   bg=t["panel"], fg=t["muted"], font=("Segoe UI", 10))
        self.lbl_status.pack(side="left", padx=8)
        for txt, cmd in [("Открыть PPTX", self.open_pptx), ("Тема", self.toggle_theme), ("Выход", self.on_exit)]:
            ttk.Button(top, text=txt, command=cmd).pack(side="right", padx=5, pady=10)

        main = tk.Frame(r, bg=t["bg"])
        main.pack(fill="both", expand=True, padx=12, pady=12)
        left = tk.Frame(main, bg=t["panel"], width=720)
        left.pack(side="left", fill="both", expand=True, padx=(0, 10))
        right = tk.Frame(main, bg=t["panel"], width=420)
        right.pack(side="right", fill="y")
        right.pack_propagate(False)

        # Left: two slides
        row = tk.Frame(left, bg=t["panel"])
        row.pack(fill="x", padx=10, pady=10)
        self.lbl_cur = tk.Label(row, text="Сейчас: 1 / 104", bg=t["panel"], fg=t["accent2"],
                                font=("Segoe UI", 11, "bold"))
        self.lbl_cur.pack(side="left")
        self.lbl_prog = tk.Label(row, text="", bg=t["panel"], fg=t["muted"], font=("Segoe UI", 10))
        self.lbl_prog.pack(side="right")
        self.img_cur_lbl = tk.Label(left, bg="black")
        self.img_cur_lbl.pack(padx=10, pady=(0, 6))
        self.lbl_next = tk.Label(left, text="Далее", bg=t["panel"], fg=t["muted"],
                                 font=("Segoe UI", 10, "bold"), anchor="w")
        self.lbl_next.pack(fill="x", padx=12)
        self.img_next_lbl = tk.Label(left, bg="black")
        self.img_next_lbl.pack(padx=10, pady=(2, 10))

        # Right: notes + controls
        tk.Label(right, text="Заметки докладчика (только здесь)", bg=t["panel"], fg=t["accent"],
                 font=("Segoe UI", 11, "bold")).pack(anchor="w", padx=12, pady=(12, 4))
        self.txt_notes = tk.Text(right, height=9, wrap="word", bg=t["bg"], fg=t["fg"],
                                 relief="flat", font=("Segoe UI", 10), padx=8, pady=6)
        self.txt_notes.pack(fill="x", padx=12)
        self.txt_notes.configure(state="disabled")

        bar1 = tk.Frame(right, bg=t["panel"])
        bar1.pack(fill="x", padx=12, pady=(10, 4))
        for txt, cmd in [("◀ Назад", self.prev_slide), ("Вперёд ▶", self.next_slide)]:
            ttk.Button(bar1, text=txt, command=cmd).pack(side="left", expand=True, fill="x", padx=2)
        bar2 = tk.Frame(right, bg=t["panel"])
        bar2.pack(fill="x", padx=12, pady=4)
        for txt, cmd in [("Перейти", self.ask_slide), ("⬛ Чёрный", self.black_screen),
                         ("⬜ Белый", self.white_screen), ("❄️ Заморозка", self.toggle_freeze)]:
            ttk.Button(bar2, text=txt, command=cmd).pack(side="left", expand=True, fill="x", padx=2)

        ttk.Button(right, text="📺 Показ (докладчик + ТВ)", command=self.start_show).pack(
            fill="x", padx=12, pady=(10, 4))
        ttk.Button(right, text="🖥 Обычный показ на весь экран", command=self.start_simple_show).pack(
            fill="x", padx=12, pady=4)
        ttk.Button(right, text="⏹ Завершить показ", command=self.stop_show).pack(
            fill="x", padx=12, pady=4)

        # Timer
        tk.Label(right, text="⏱ Таймер урока", bg=t["panel"], fg=t["accent"],
                 font=("Segoe UI", 11, "bold")).pack(anchor="w", padx=12, pady=(14, 2))
        trow = tk.Frame(right, bg=t["panel"])
        trow.pack(fill="x", padx=12, pady=4)
        self.lbl_timer = tk.Label(trow, text="00:00", bg=t["panel"], fg=t["fg"],
                                  font=("Consolas", 22, "bold"), width=8)
        self.lbl_timer.pack(side="left")
        ttk.Button(trow, text="▶ / ⏸", command=self.toggle_timer).pack(side="left", padx=3)
        ttk.Button(trow, text="↺", command=self.reset_timer).pack(side="left", padx=3)
        ttk.Button(trow, text="Отметка", command=self.add_lap).pack(side="left", padx=3)
        self.lbl_laps = tk.Label(right, text="", bg=t["panel"], fg=t["muted"],
                                 font=("Segoe UI", 9), wraplength=390, justify="left")
        self.lbl_laps.pack(anchor="w", padx=12)

        # Stars
        tk.Label(right, text="⭐ Звёздочки по именам", bg=t["panel"], fg=t["accent"],
                 font=("Segoe UI", 11, "bold")).pack(anchor="w", padx=12, pady=(12, 4))
        self.stars_frame = tk.Frame(right, bg=t["panel"])
        self.stars_frame.pack(fill="x", padx=12)
        add = tk.Frame(right, bg=t["panel"])
        add.pack(fill="x", padx=12, pady=6)
        self.entry_name = ttk.Entry(add, font=("Segoe UI", 10))
        self.entry_name.pack(side="left", fill="x", expand=True, padx=(0, 5))
        self.entry_name.bind("<Return>", lambda e: self.add_star_name())
        ttk.Button(add, text="+ Имя", command=self.add_star_name).pack(side="left", padx=2)
        ttk.Button(add, text="🎲 Кто?", command=self.pick_random).pack(side="left", padx=2)
        ttk.Button(add, text="Сброс", command=self.reset_stars).pack(side="left", padx=2)
        self.lbl_pick = tk.Label(right, text="", bg=t["panel"], fg=t["accent2"],
                                 font=("Segoe UI", 11, "bold"))
        self.lbl_pick.pack(anchor="w", padx=12)

    def _render_stars(self):
        for w in self.stars_frame.winfo_children():
            w.destroy()
        for name in self.stars_names:
            row = tk.Frame(self.stars_frame, bg=self.theme["bg"])
            row.pack(fill="x", pady=2)
            tk.Label(row, text=name, bg=self.theme["bg"], fg=self.theme["fg"],
                     font=("Segoe UI", 10, "bold")).pack(side="left", padx=8)
            tk.Label(row, text=str(self.stars_counts.get(name, 0)), bg=self.theme["bg"],
                     fg=self.theme["accent"], font=("Consolas", 12, "bold")).pack(side="right", padx=8)
            ttk.Button(row, text="+1", width=4, command=lambda n=name: self.add_star(n)).pack(side="right", padx=2)
            ttk.Button(row, text="−", width=3, command=lambda n=name: self.sub_star(n)).pack(side="right", padx=2)
            ttk.Button(row, text="×", width=3, command=lambda n=name: self.del_star(n)).pack(side="right", padx=2)
        save_json(CONFIG_PATH, {**CONFIG, "stars_names": self.stars_names, "stars_counts": self.stars_counts})

    def add_star(self, name):
        self.stars_counts[name] = self.stars_counts.get(name, 0) + 1
        self._render_stars()

    def sub_star(self, name):
        self.stars_counts[name] = max(0, self.stars_counts.get(name, 0) - 1)
        self._render_stars()

    def del_star(self, name):
        if name in self.stars_names:
            self.stars_names.remove(name)
            self.stars_counts.pop(name, None)
            self._render_stars()

    def add_star_name(self):
        name = self.entry_name.get().strip()
        if not name:
            return
        if name not in self.stars_names:
            self.stars_names.append(name)
            self.stars_counts.setdefault(name, 0)
        self.entry_name.delete(0, "end")
        self._render_stars()

    def reset_stars(self):
        for n in self.stars_names:
            self.stars_counts[n] = 0
        self.lbl_pick.config(text="")
        self._render_stars()

    def pick_random(self):
        if not self.stars_names:
            return
        self.lbl_pick.config(text="🎲 " + random.choice(self.stars_names))

    # ---------- Slide navigation ----------
    def update_view(self):
        i = self.index
        img = self.deck.photo(i, "preview")
        if img is not None:
            self.img_cur_lbl.configure(image=img)
            self.img_cur_lbl.image = img
        if i + 1 < self.deck.count:
            nxt = self.deck.photo(i + 1, "preview")
            if nxt is not None:
                self.img_next_lbl.configure(image=nxt)
                self.img_next_lbl.image = nxt
            self.lbl_next.config(text=f"Далее: {self.deck.title(i + 1)[:90]}")
        else:
            self.img_next_lbl.configure(image="")
            self.lbl_next.config(text="Далее: конец презентации")
        self.lbl_cur.config(text=f"Сейчас: {i + 1} / {self.deck.count}")
        self.lbl_prog.config(text=f"Слайд {i + 1} из {self.deck.count} · {self.deck.title(i)[:60]}")
        self.txt_notes.configure(state="normal")
        self.txt_notes.delete("1.0", "end")
        self.txt_notes.insert("1.0", self.deck.note(i) or "Заметок для этого слайда нет")
        self.txt_notes.configure(state="disabled")
        self.push_to_tv()

    def show_slide(self, new_index):
        self.index = max(0, min(self.deck.count - 1, new_index))
        self.blank = "normal"
        self.frozen = False
        self.update_view()

    def next_slide(self, *_):
        self.show_slide(self.index + 1)

    def prev_slide(self, *_):
        self.show_slide(self.index - 1)

    def ask_slide(self):
        v = filedialog.askstring("Переход к слайду", f"Номер слайда (1–{self.deck.count}):", parent=self.root)
        if v and v.strip().isdigit():
            self.show_slide(int(v.strip()) - 1)

    def black_screen(self):
        self.blank = "normal" if self.blank == "black" else "black"
        self.push_to_tv()

    def white_screen(self):
        self.blank = "normal" if self.blank == "white" else "white"
        self.push_to_tv()

    def toggle_freeze(self):
        if not self.frozen:
            self.frozen = True
            self.frozen_index = self.index
            self.blank = "normal"
        else:
            self.frozen = False
        self.push_to_tv()

    # ---------- Presentation / second monitor ----------
    def start_show(self):
        monitors = list_monitors()
        if len(monitors) < 2:
            messagebox.showinfo(APP_NAME, "Второй экран не найден.\nПодключите ТВ/проектор (HDMI) и выберите «Расширить экран» в Windows,\nлибо запустите «Обычный показ» на этом экране.")
            self.start_simple_show()
            return
        if self.audience is None or not self.audience.winfo_exists():
            self.audience = AudienceView(self.root, self.deck)
        primary = (0, 0, self.root.winfo_screenwidth(), self.root.winfo_screenheight())
        target = None
        for m in monitors:
            if m[:2] != primary[:2] and m[2] > 200:
                target = m
                break
        if target is None:
            target = monitors[-1]
        self.audience.geometry(f"{target[2]}x{target[3]}+{target[0]}+{target[1]}")
        self.audience.update_idletasks()
        place_window_on_monitor(self.audience, target)
        self.audience.deiconify()
        self.show_running = True
        self.push_to_tv()

    def start_simple_show(self):
        if self.audience is None or not self.audience.winfo_exists():
            self.audience = AudienceView(self.root, self.deck)
        m = (0, 0, self.root.winfo_screenwidth(), self.root.winfo_screenheight())
        self.audience.geometry(f"{m[2]}x{m[3]}+0+0")
        self.audience.update_idletasks()
        place_window_on_monitor(self.audience, m)
        self.audience.deiconify()
        self.show_running = True
        self.push_to_tv()

    def stop_show(self, *_):
        self.show_running = False
        if self.audience is not None:
            try:
                self.audience.destroy()
            except Exception:
                pass
            self.audience = None

    def push_to_tv(self):
        if self.audience is not None and self.audience.winfo_exists():
            self.audience.show(self.index, self.blank, self.frozen_index if self.frozen else None)

    # ---------- Timer ----------
    def toggle_timer(self):
        self.timer_running = not self.timer_running
        if self.timer_running:
            self._tick_timer()

    def reset_timer(self):
        self.timer_running = False
        self.timer_seconds = 0
        self.lbl_laps.config(text="")
        self._paint_timer()

    def add_lap(self):
        prev = self.lbl_laps.cget("text")
        lap = self._fmt(self.timer_seconds)
        self.lbl_laps.config(text=(prev + " · " if prev else "Отметки: ") + lap)

    def _fmt(self, sec):
        return f"{sec // 60:02d}:{sec % 60:02d}"

    def _paint_timer(self):
        self.lbl_timer.config(text=self._fmt(self.timer_seconds))

    def _tick_timer(self):
        if not self.timer_running:
            return
        self.timer_seconds += 1
        self._paint_timer()
        self.root.after(1000, self._tick_timer)

    # ---------- Extras ----------
    def toggle_theme(self):
        cur = CONFIG.get("theme", "dark")
        nxt = "light" if cur == "dark" else "dark"
        CONFIG["theme"] = nxt
        save_json(CONFIG_PATH, CONFIG)
        messagebox.showinfo(APP_NAME, "Тема сменится при следующем запуске программы.")

    def open_pptx(self):
        path = filedialog.askopenfilename(title="Открыть презентацию",
                                          filetypes=[("PowerPoint", "*.pptx"), ("Все файлы", "*.*")])
        if not path:
            return
        try:
            from pptx import Presentation
            from PIL import Image, ImageTk
        except Exception:
            messagebox.showinfo(APP_NAME, "Для открытия своих PPTX нужны библиотеки python-pptx и Pillow.\nВстроенная презентация «Города России» работает без них.")
            return
        messagebox.showinfo(APP_NAME, "Файл выбран:\n" + os.path.basename(path) + "\n\nЛёгкая версия предназначена для встроенной презентации «Города России». Для полной работы с любыми PPTX используйте полную версию SlideShow Pro.")

    def on_exit(self):
        self.stop_show()
        self.root.destroy()

    def _bind_keys(self):
        r = self.root
        r.bind("<Right>", lambda e: self.next_slide())
        r.bind("<Left>", lambda e: self.prev_slide())
        r.bind("<space>", lambda e: self.next_slide())
        r.bind("<Home>", lambda e: self.show_slide(0))
        r.bind("<End>", lambda e: self.show_slide(self.deck.count - 1))
        r.bind("<Escape>", lambda e: self.stop_show())
        r.bind("b", lambda e: self.black_screen())
        r.bind("w", lambda e: self.white_screen())
        r.bind("f", lambda e: self.toggle_freeze())
        r.bind("g", lambda e: self.ask_slide())


def main():
    root = tk.Tk()
    LiteApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
