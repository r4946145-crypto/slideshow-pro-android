using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

class SlideShowProLauncher {
    [STAThread]
    static void Main() {
        try {
            string exe = Assembly.GetExecutingAssembly().Location;
            if (string.IsNullOrEmpty(exe)) exe = Process.GetCurrentProcess().MainModule.FileName;
            long zipOffset;
            long zipSize;
            using (FileStream fs = new FileStream(exe, FileMode.Open, FileAccess.Read, FileShare.Read)) {
                if (fs.Length < 16) throw new Exception("Повреждён файл запуска.");
                fs.Seek(-16, SeekOrigin.End);
                byte[] footer = new byte[16];
                ReadExact(fs, footer, 0, 16);
                string magic = Encoding.ASCII.GetString(footer, 0, 8);
                if (magic != "SSPRO1EX") throw new Exception("Не найден встроенный архив приложения.");
                zipOffset = BitConverter.ToInt64(footer, 8);
                zipSize = fs.Length - 16 - zipOffset;
                if (zipOffset < 0 || zipSize <= 0) throw new Exception("Повреждён встроенный архив.");
            }

            string baseDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SlideShowProLite");
            string appDir = Path.Combine(baseDir, "app");
            string marker = Path.Combine(baseDir, "installed-lite-v1.txt");
            string vbs = Path.Combine(appDir, "SlideShowProLite", "SlideShow Pro Lite.vbs");
            bool needInstall = !File.Exists(marker) || !File.Exists(vbs);

            if (needInstall) {
                Application.EnableVisualStyles();
                ProgressForm pf = new ProgressForm();
                pf.ZipPath = exe;
                pf.ZipOffset = zipOffset;
                pf.ZipSize = zipSize;
                pf.InstallDir = appDir;
                pf.MarkerPath = marker;
                pf.VbsPath = vbs;
                Application.Run(pf);
                if (pf.Error != null) {
                    MessageBox.Show("Не удалось подготовить SlideShow Pro Lite.\n\n" + pf.Error.Message,
                        "SlideShow Pro Lite", MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }
                if (!pf.Completed) return; // user closed
            }

            if (!File.Exists(vbs)) throw new Exception("Не найден файл запуска:\n" + vbs);
            ProcessStartInfo psi = new ProcessStartInfo();
            psi.FileName = "wscript.exe";
            psi.Arguments = "\"" + vbs + "\"";
            psi.WorkingDirectory = Path.GetDirectoryName(vbs);
            psi.UseShellExecute = false;
            Process.Start(psi);
        } catch (Exception ex) {
            try { MessageBox.Show(ex.Message, "SlideShow Pro Lite", MessageBoxButtons.OK, MessageBoxIcon.Error); } catch {}
        }
    }

    static void ReadExact(Stream s, byte[] buf, int off, int count) {
        int total = 0;
        while (total < count) {
            int n = s.Read(buf, off + total, count - total);
            if (n <= 0) throw new EndOfStreamException("Неожиданный конец файла.");
            total += n;
        }
    }
}

class ProgressForm : Form {
    public string ZipPath;
    public long ZipOffset;
    public long ZipSize;
    public string InstallDir;
    public string MarkerPath;
    public string VbsPath;
    public Exception Error;
    public bool Completed;

    private ProgressBar bar;
    private Label label;
    private System.ComponentModel.BackgroundWorker worker;

    public ProgressForm() {
        Text = "SlideShow Pro Lite — подготовка";
        Width = 520;
        Height = 170;
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;

        Label title = new Label();
        title.Text = "Подготовка Lite (один раз)...";
        title.AutoSize = false;
        title.Left = 16; title.Top = 16; title.Width = 470; title.Height = 22;
        Controls.Add(title);

        bar = new ProgressBar();
        bar.Left = 16; bar.Top = 48; bar.Width = 470; bar.Height = 24;
        bar.Minimum = 0; bar.Maximum = 1000;
        Controls.Add(bar);

        label = new Label();
        label.Text = "Распаковка файлов...";
        label.AutoSize = false;
        label.Left = 16; label.Top = 82; label.Width = 470; label.Height = 20;
        Controls.Add(label);

        worker = new System.ComponentModel.BackgroundWorker();
        worker.WorkerReportsProgress = true;
        worker.DoWork += DoWork;
        worker.ProgressChanged += OnProgress;
        worker.RunWorkerCompleted += OnDone;
        Load += delegate { worker.RunWorkerAsync(); };
    }

    void DoWork(object sender, System.ComponentModel.DoWorkEventArgs e) {
        if (Directory.Exists(InstallDir)) {
            try { Directory.Delete(InstallDir, true); } catch {}
        }
        Directory.CreateDirectory(InstallDir);

        using (FileStream fs = new FileStream(ZipPath, FileMode.Open, FileAccess.Read, FileShare.Read)) {
            fs.Seek(ZipOffset, SeekOrigin.Begin);
            using (PartialStream ps = new PartialStream(fs, ZipSize)) {
                using (ZipArchive z = new ZipArchive(ps, ZipArchiveMode.Read)) {
                    int total = 0;
                    foreach (ZipArchiveEntry entry in z.Entries) total++;
                    int done = 0;
                    foreach (ZipArchiveEntry entry in z.Entries) {
                        string full = Path.Combine(InstallDir, entry.FullName.Replace('/', Path.DirectorySeparatorChar));
                        if (string.IsNullOrEmpty(entry.Name)) {
                            Directory.CreateDirectory(full);
                        } else {
                            string dir = Path.GetDirectoryName(full);
                            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                            using (Stream src = entry.Open()) {
                                using (FileStream dst = new FileStream(full, FileMode.Create, FileAccess.Write)) {
                                    CopyStream(src, dst);
                                }
                            }
                        }
                        done++;
                        int pct = total == 0 ? 1000 : (int)((done * 1000L) / total);
                        worker.ReportProgress(pct, done + " / " + total);
                    }
                }
            }
        }
        Directory.CreateDirectory(Path.GetDirectoryName(MarkerPath));
        File.WriteAllText(MarkerPath, DateTime.Now.ToString("s"));
    }

    void CopyStream(Stream src, Stream dst) {
        byte[] buffer = new byte[1024 * 1024];
        int n;
        while ((n = src.Read(buffer, 0, buffer.Length)) > 0) dst.Write(buffer, 0, n);
    }

    void OnProgress(object sender, System.ComponentModel.ProgressChangedEventArgs e) {
        int v = e.ProgressPercentage;
        if (v < 0) v = 0; if (v > 1000) v = 1000;
        bar.Value = v;
        if (e.UserState != null) label.Text = "Распаковка файлов... " + e.UserState.ToString();
    }

    void OnDone(object sender, System.ComponentModel.RunWorkerCompletedEventArgs e) {
        if (e.Error != null) Error = e.Error;
        else Completed = true;
        Close();
    }
}

// Reads only a subrange of an underlying stream (the embedded zip).
class PartialStream : Stream {
    private Stream inner;
    private long start;
    private long length;
    private long pos;
    public PartialStream(Stream inner, long length) {
        this.inner = inner;
        this.start = inner.Position;
        this.length = length;
        this.pos = 0;
    }
    public override bool CanRead { get { return true; } }
    public override bool CanSeek { get { return true; } }
    public override bool CanWrite { get { return false; } }
    public override long Length { get { return length; } }
    public override long Position {
        get { return pos; }
        set { Seek(value, SeekOrigin.Begin); }
    }
    public override int Read(byte[] buffer, int offset, int count) {
        if (pos >= length) return 0;
        long remain = length - pos;
        if (count > remain) count = (int)remain;
        inner.Seek(start + pos, SeekOrigin.Begin);
        int n = inner.Read(buffer, offset, count);
        pos += n;
        return n;
    }
    public override long Seek(long offset, SeekOrigin origin) {
        long target;
        if (origin == SeekOrigin.Begin) target = offset;
        else if (origin == SeekOrigin.Current) target = pos + offset;
        else target = length + offset;
        if (target < 0) target = 0;
        if (target > length) target = length;
        pos = target;
        inner.Seek(start + pos, SeekOrigin.Begin);
        return pos;
    }
    public override void Flush() {}
    public override void SetLength(long value) { throw new NotSupportedException(); }
    public override void Write(byte[] buffer, int offset, int count) { throw new NotSupportedException(); }
}
