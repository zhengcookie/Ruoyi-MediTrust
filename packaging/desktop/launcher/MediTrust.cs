// MediTrust Windows 启动器（.NET Framework 4.8，单文件 exe，无外部依赖）
// 流程：检测 WSL2 → 离线导入发行版（wsl/rootfs.tar）→ 复制运行资源到 /opt/meditrust
//      → 安装 systemd 单元 → start-all.sh → 读取实际端口打开浏览器 → 常驻前台 manager 保持 WSL 存活
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;

namespace MediTrust.Launcher
{
    internal static class Program
    {
        // 发行版名默认 MediTrust；可用环境变量 MEDITRUST_DISTRO 覆盖（自测专用，
        // 避免把开发机上正在用的同名发行版当成"已安装"而跳过离线导入路径）。
        private static readonly string DistroName =
            string.IsNullOrEmpty(Environment.GetEnvironmentVariable("MEDITRUST_DISTRO"))
                ? "MediTrust"
                : Environment.GetEnvironmentVariable("MEDITRUST_DISTRO");
        private const string WslPrefix = "/opt/meditrust";
        private static string _logPath;
        private static string _packageRoot;
        private static string _installRoot;
        private static Process _manager;

        private static int Main(string[] args)
        {
            Console.OutputEncoding = Encoding.UTF8;
            try
            {
                _packageRoot = AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
                _installRoot = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MediTrust");
                Directory.CreateDirectory(Path.Combine(_installRoot, "logs"));
                _logPath = Path.Combine(_installRoot, "logs", "launcher.log");
                Log("==== MediTrust 启动器 " + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " ====");
                Log("发行包目录: " + _packageRoot);

                bool installOnly = Array.IndexOf(args, "--install-only") >= 0;
                bool statusOnly = Array.IndexOf(args, "--status") >= 0;

                if (!CheckWsl()) { Pause(); return 2; }
                if (!EnsureDistro()) { Pause(); return 3; }
                if (!CopyRuntimeToWsl()) { Pause(); return 4; }
                if (!Provision()) { Pause(); return 8; }
                if (!InstallUnits()) { Pause(); return 5; }
                if (installOnly) { Console.WriteLine("[MediTrust] 安装完成（--install-only）。"); return 0; }
                if (statusOnly) { RunWsl("systemctl --no-pager status meditrust.target", true); return 0; }

                if (!StartAll()) { Pause(); return 6; }
                string port = ReadPort();
                if (string.IsNullOrEmpty(port)) { Console.WriteLine("[MediTrust] 未能读取后端端口。"); Pause(); return 7; }
                // 必须带 /index.html：后端根路径是 RuoYi 的欢迎文本，不是 SPA 外壳；
                // 且直接进子路由会被安全过滤器拦成 401 JSON。
                string url = "http://127.0.0.1:" + port + "/index.html";
                Console.WriteLine("[MediTrust] 就绪，正在打开浏览器: " + url);
                try { Process.Start(url); } catch (Exception ex) { Log("打开浏览器失败: " + ex.Message); }

                // 前台常驻：让 WSL 实例在服务运行期间保持存活，并监控服务
                Console.WriteLine("[MediTrust] 服务运行中。按 Ctrl+C 或关闭本窗口将按序停止服务。");
                _manager = StartWslProcess("-d " + DistroName + " -u root -- " + WslPrefix + "/scripts/manager.sh");
                Console.CancelKeyPress += delegate(object sender, ConsoleCancelEventArgs e)
                {
                    e.Cancel = true;
                    StopAll();
                };
                _manager.WaitForExit();
                // manager 只在"救不回来"或"target 被整体停掉"时才以非 0 退出，
                // 这时必须让用户看到原因，而不是悄无声息地关掉窗口。
                int managerExit = _manager.ExitCode;
                if (managerExit != 0)
                {
                    Console.WriteLine("[MediTrust] 服务异常退出（manager 退出码 " + managerExit + "），详见上方日志。");
                    Pause();
                    return 9;
                }
                return 0;
            }
            catch (Exception ex)
            {
                Log("未处理异常: " + ex);
                Console.WriteLine("[MediTrust] 启动失败: " + ex.Message);
                Pause();
                return 1;
            }
        }

        private static void Pause()
        {
            Console.WriteLine("按任意键退出……");
            try { Console.ReadKey(true); } catch { }
        }

        private static void Log(string msg)
        {
            Console.WriteLine(msg);
            try { File.AppendAllText(_logPath, msg + Environment.NewLine, Encoding.UTF8); } catch { }
        }

        private static string ToWslPath(string winPath)
        {
            string p = Path.GetFullPath(winPath).Replace('\\', '/');
            if (p.Length >= 2 && p[1] == ':')
            {
                p = "/mnt/" + char.ToLowerInvariant(p[0]) + p.Substring(2);
            }
            return p;
        }

        private static ProcessStartInfo WslPsi(string arguments, bool redirect)
        {
            ProcessStartInfo psi = new ProcessStartInfo("wsl.exe", arguments);
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            psi.RedirectStandardOutput = redirect;
            psi.RedirectStandardError = redirect;
            // 只有重定向了标准流才允许设置编码；否则 Process.Start 会抛
            // InvalidOperationException「只有在重定向标准输出时才支持 StandardOutputEncoding」。
            // StartWslProcess(前台管理进程、要直接继承控制台)走的正是 redirect=false。
            if (redirect)
            {
                psi.StandardOutputEncoding = Encoding.UTF8;
                psi.StandardErrorEncoding = Encoding.UTF8;
            }
            return psi;
        }

        private static Process StartWslProcess(string arguments)
        {
            return Process.Start(WslPsi(arguments, false));
        }

        private static int RunWsl(string arguments, bool echo)
        {
            return RunWsl(arguments, echo, 60000);
        }

        // 带超时：WSL 服务卡死时（虚拟机起来但发行版 init 不跑）wsl.exe 会永久挂起，
        // 这里必须主动超时并杀掉子进程，否则启动器表现为“双击后没有任何反应”。
        private static int RunWsl(string arguments, bool echo, int timeoutMs)
        {
            try
            {
                using (Process p = new Process())
                {
                    p.StartInfo = WslPsi(arguments, true);
                    p.Start();
                    // 并行读取 stdout/stderr，避免任一管道写满导致互相等待。
                    System.Threading.Tasks.Task<string> errTask =
                        System.Threading.Tasks.Task.Factory.StartNew(delegate { return p.StandardError.ReadToEnd(); });
                    System.Threading.Tasks.Task<string> outTask =
                        System.Threading.Tasks.Task.Factory.StartNew(delegate { return p.StandardOutput.ReadToEnd(); });

                    if (!p.WaitForExit(timeoutMs))
                    {
                        try { p.Kill(); } catch { }
                        Log("wsl 命令超时（" + (timeoutMs / 1000) + " 秒），已强制结束: wsl " + arguments);
                        Console.Error.WriteLine("[MediTrust] WSL 无响应。请以管理员身份执行 `wsl --shutdown`，或重启电脑后重试。");
                        return -2;
                    }

                    string output = outTask.Result;
                    string err = errTask.Result;
                    p.WaitForExit();
                    if (echo && output.Length > 0) Console.Write(output);
                    if (echo && err.Length > 0) Console.Error.Write(err);
                    if (p.ExitCode != 0 && echo)
                    {
                        Log("wsl 退出码 " + p.ExitCode + ": " + err.Trim());
                    }
                    return p.ExitCode;
                }
            }
            catch (Exception ex)
            {
                Log("执行 wsl 失败: " + ex.Message);
                return -1;
            }
        }

        private static bool CheckWsl()
        {
            int code = RunWsl("--status", false);
            if (code != 0)
            {
                Log("未检测到可用的 WSL2。");
                Console.WriteLine("MediTrust 需要 WSL2。请以管理员身份在 PowerShell 执行：");
                Console.WriteLine("  wsl --install --no-distribution");
                Console.WriteLine("然后重启电脑，再次双击 MediTrust.exe。");
                return false;
            }
            return true;
        }

        // 注意：`wsl.exe -l -q` 的输出是 UTF-16LE，按 UTF-8 解析会变成乱码，
        // 结果就是「发行版明明已经导入，却每次都被判定为不存在并重试 --import」，
        // 最终撞上 ERROR_ALREADY_EXISTS。直接探活不涉及编码，最可靠。
        private static bool HasDistro()
        {
            int code = RunWsl("-d " + DistroName + " -u root -- true", false, 60000);
            if (code == 0) return true;
            try
            {
                using (Process p = new Process())
                {
                    p.StartInfo = WslPsi("-l -q", true);
                    p.StartInfo.StandardOutputEncoding = Encoding.Unicode;
                    p.Start();
                    string output = p.StandardOutput.ReadToEnd();
                    p.WaitForExit();
                    foreach (string line in output.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                    {
                        if (line.Trim().Trim('\0') == DistroName) return true;
                    }
                }
            }
            catch (Exception ex) { Log("查询发行版失败: " + ex.Message); }
            return false;
        }

        private static bool EnsureDistro()
        {
            if (HasDistro()) { Log("已存在 WSL 发行版: " + DistroName); return true; }
            string rootfs = Path.Combine(_packageRoot, "wsl", "rootfs.tar");
            if (!File.Exists(rootfs))
            {
                Log("缺少离线根文件系统: " + rootfs);
                Console.WriteLine("发行包缺少 wsl/rootfs.tar，无法离线导入运行环境。");
                return false;
            }
            string target = Path.Combine(_installRoot, "wsl");
            Directory.CreateDirectory(target);
            Log("正在离线导入发行版（不访问网络）……");
            int code = RunWsl("--import " + DistroName + " \"" + target + "\" \"" + rootfs + "\" --version 2", true, 900000);
            if (code != 0)
            {
                // 导入失败但发行版其实已存在（上次导入中断/并发启动），继续往下走。
                if (HasDistro()) { Log("发行版已存在，跳过导入"); }
                else { Log("wsl --import 失败，退出码 " + code); return false; }
            }
            // 导入的发行版需要启用 systemd 才能用同一套 unit
            string conf = "grep -q 'systemd=true' /etc/wsl.conf 2>/dev/null || printf '[boot]\\nsystemd=true\\n' >> /etc/wsl.conf";
            RunWsl("-d " + DistroName + " -u root -- bash -lc \"" + conf + "\"", true);
            return true;
        }

        private static bool CopyRuntimeToWsl()
        {
            string src = ToWslPath(_packageRoot);
            string items = "app runtime scripts config systemd desktop MediTrust.sh";
            string script =
                "set -e; mkdir -p " + WslPrefix + "; " +
                "tar -C '" + src + "' -cf - " + items + " | tar -C " + WslPrefix + " -xf -; " +
                "chmod +x " + WslPrefix + "/MediTrust.sh " + WslPrefix + "/scripts/*.sh " + WslPrefix + "/scripts/lib/*.sh; " +
                "mkdir -p " + WslPrefix + "/data/{mysql,redis,fisco,secrets,run,logs,uploads}";
            Log("正在把运行资源复制到 WSL 文件系统 " + WslPrefix + " ……");
            int code = RunWsl("-d " + DistroName + " -u root -- bash -lc \"" + script + "\"", true, 900000);
            if (code != 0) { Log("复制运行资源失败，退出码 " + code); return false; }
            return true;
        }

        private static bool Provision()
        {
            Log("首次准备（生成密钥 + 初始化数据库）……");
            int code = RunWsl("-d " + DistroName + " -u root -- bash -lc \"MEDITRUST_PREFIX=" + WslPrefix + " " + WslPrefix + "/scripts/provision.sh\"", true, 600000);
            if (code != 0) { Log("provision.sh 失败，退出码 " + code); return false; }
            return true;
        }

        private static bool InstallUnits()
        {
            Log("安装 systemd 单元 ……");
            int code = RunWsl("-d " + DistroName + " -u root -- bash -lc \"MEDITRUST_PREFIX=" + WslPrefix + " " + WslPrefix + "/scripts/install-units.sh\"", true);
            return code == 0;
        }

        private static bool StartAll()
        {
            Log("启动服务（systemd: meditrust.target）……");
            int code = RunWsl("-d " + DistroName + " -u root -- bash -lc \"MEDITRUST_PREFIX=" + WslPrefix + " " + WslPrefix + "/scripts/start-all.sh\"", true, 300000);
            if (code != 0) { Log("start-all.sh 失败，退出码 " + code); return false; }
            return true;
        }

        private static string ReadPort()
        {
            try
            {
                using (Process p = new Process())
                {
                    p.StartInfo = WslPsi("-d " + DistroName + " -u root -- cat " + WslPrefix + "/data/run/backend.port", true);
                    p.Start();
                    string output = p.StandardOutput.ReadToEnd();
                    p.WaitForExit();
                    string s = output.Trim().Trim('\0');
                    int n;
                    if (int.TryParse(s, out n) && n > 0 && n < 65536) return s;
                }
            }
            catch (Exception ex) { Log("读取端口失败: " + ex.Message); }
            return "";
        }

        private static void StopAll()
        {
            Log("正在按序停止服务 ……");
            try
            {
                // 必须让 WSL 里的 manager 自己收尾（它 trap TERM → stop-all.sh → 退出）。
                // 先 _manager.Kill() 杀的是 Windows 侧的 wsl.exe，WSL 内的 manager.sh 会变成孤儿
                // 继续每 5 秒把刚停掉的服务拉起来，和随后的 stop-all.sh 直接打架。
                RunWsl("-d " + DistroName + " -u root -- bash -lc \"p=" + WslPrefix + "/data/run/manager.pid; "
                     + "[ -f $p ] && kill -TERM $(cat $p) 2>/dev/null; true\"", false, 20000);
                if (_manager != null && !_manager.HasExited)
                {
                    if (!_manager.WaitForExit(60000))
                    {
                        _manager.Kill();
                        _manager.WaitForExit(5000);
                    }
                }
                // 兜底：manager 不在或没停干净时再显式停一次（stop-all.sh 幂等）
                RunWsl("-d " + DistroName + " -u root -- bash -lc \"MEDITRUST_PREFIX=" + WslPrefix + " " + WslPrefix + "/scripts/stop-all.sh\"", false);
            }
            catch (Exception ex) { Log("停止服务失败: " + ex.Message); }
            Console.WriteLine("[MediTrust] 已停止。");
        }
    }
}
