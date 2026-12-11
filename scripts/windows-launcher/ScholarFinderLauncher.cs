using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Reflection;
using System.Security;
using System.Security.Cryptography;
using System.Windows.Forms;
using Microsoft.Win32;

[assembly: AssemblyTitle("Scholar Finder Launcher")]
[assembly: AssemblyProduct("Scholar Finder")]
[assembly: AssemblyDescription("Starts Scholar Finder locally after confirmation")]
[assembly: System.Runtime.Versioning.TargetFramework(".NETFramework,Version=v4.7.2")]

internal static class ScholarFinderLauncher
{
    private const string ProjectResource = "scholar-finder.zip";
    private const string ProjectChecksumResource = "scholar-finder.zip.sha256";
    private const string ProjectLaunchEntry = "scholar-finder/scripts/Launch-Local.ps1";
    private const string NodeDirectory = "node-v24.18.0-win-x64";
    private const string PowerShellDirectory = "powershell-7.6.11-win-x64";
    private const string NodeUrl = "https://nodejs.org/dist/v24.18.0/node-v24.18.0-win-x64.zip";
    private const string PowerShellUrl = "https://github.com/PowerShell/PowerShell/releases/download/v7.6.11/PowerShell-7.6.11-win-x64.zip";
    // Official Node.js release SHASUMS256.txt and PowerShell release artifacts.
    private const string NodeChecksum = "0ae68406b42d7725661da979b1403ec9926da205c6770827f33aac9d8f26e821";
    private const string PowerShellChecksum = "6be9b24d7675e053209e4c7a388f01524d95c8eb083523b45ee40523d91a463a";
    private const long MaxDownloadBytes = 160L * 1024 * 1024;
    private const long MaxExtractedBytes = 650L * 1024 * 1024;
    private const int MinimumSetupGiB = 4;
    private const long MinimumSetupSpace = MinimumSetupGiB * 1024L * 1024 * 1024;
    private const string LocationFile = "install-location.txt";
    private const string OwnerMarker = ".scholar-finder-root";
    private const string LiveLink = "scholarfinder://live";
    private const string LocalAddress = "http://127.0.0.1:8000/";
    private const string ProtocolKey = @"Software\Classes\scholarfinder";
    private const string ProtocolOwner = "ScholarFinderLauncher";

    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Length == 1 && args[0] == "--verify")
        {
            try
            {
                using (Stream project = OpenResource(ProjectResource))
                    Console.WriteLine("Verified embedded project ZIP SHA-256: " + VerifyProject(project));
                return 0;
            }
            catch (Exception error)
            {
                Console.Error.WriteLine(error.Message);
                return 1;
            }
        }
        bool openLive = args.Length == 1 && IsLiveLink(args[0]);
        if (args.Length != 0 && !openLive) return 2;

        if (!Console.IsOutputRedirected) Console.Title = "Scholar Finder";
        DialogResult consent = MessageBox.Show(
            openLive ? "تشغيل البث المباشر على هذا الجهاز؟" :
                "تشغيل خريطة المنح على هذا الجهاز؟\n\n" +
                "في المرة الأولى، ننزّل أدوات التشغيل وقد يستغرق ذلك عدة دقائق. " +
                "بعد الإعداد، يمكنك فتح البث من زر الموقع.",
            "خريطة المنح", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
            MessageBoxDefaultButton.Button2, MessageBoxOptions.RightAlign | MessageBoxOptions.RtlReading);
        if (consent != DialogResult.Yes) return 0;

        Console.WriteLine("Scholar Finder - Run locally");
        Console.WriteLine("Leave this window open while the local app starts.");

        try
        {
            string localData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            if (String.IsNullOrEmpty(localData)) throw new IOException("Windows did not provide a local application data folder.");
            RunSetup(Path.Combine(localData, "ScholarFinder"), true, openLive);
            return 0;
        }
        catch (Exception error)
        {
            Console.Error.WriteLine();
            Console.Error.WriteLine(error.Message);
            Console.Error.WriteLine("Press Enter to close this window.");
            Console.ReadLine();
            return 1;
        }
    }

    private static bool IsLiveLink(string value)
    {
        return String.Equals(value, LiveLink, StringComparison.OrdinalIgnoreCase) ||
            String.Equals(value, LiveLink + "/", StringComparison.OrdinalIgnoreCase);
    }

    private static void RunSetup(string settingsDirectory, bool openBrowser, bool openLive)
    {
        string settingsRoot = PrepareDirectory(settingsDirectory);
        string lockPath = Path.Combine(settingsRoot, "setup.lock");
        RefuseReparsePoint(lockPath);

        using (FileStream installLock = new FileStream(lockPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None))
        {
            string appRoot = ResolveAppRoot(settingsRoot);
            if (appRoot == null) return;
            string installs = PrepareDirectory(Path.Combine(appRoot, "releases"));
            string runtimes = PrepareDirectory(Path.Combine(appRoot, "tools"));
            string checkout = InstallProject(installs);
            string powerShell = EnsureTool(runtimes, PowerShellDirectory, PowerShellUrl, PowerShellChecksum, "pwsh.exe");
            string policyArgument = PowerShellPolicyArgument(powerShell);
            string node = EnsureTool(runtimes, NodeDirectory, NodeUrl, NodeChecksum, Path.Combine(NodeDirectory, "node.exe"));
            string nodeHome = Path.GetDirectoryName(node);
            RequireFile(Path.Combine(nodeHome, "npm.cmd"));

            Console.WriteLine("Starting Scholar Finder on this computer...");
            string scriptArgument = "-File \"" + Path.Combine(checkout, "scripts", "Launch-Local.ps1") + "\" -NoBrowser";
            var start = new ProcessStartInfo(powerShell, "-NoProfile " + policyArgument + scriptArgument);
            start.UseShellExecute = false;
            start.WorkingDirectory = checkout;
            start.EnvironmentVariables["PATH"] = nodeHome + Path.PathSeparator + start.EnvironmentVariables["PATH"];
            string cache = PrepareDirectory(Path.Combine(appRoot, "cache"));
            string temporary = PrepareDirectory(Path.Combine(cache, "temp"));
            start.EnvironmentVariables["npm_config_cache"] = PrepareDirectory(Path.Combine(cache, "npm"));
            start.EnvironmentVariables["COURSIER_CACHE"] = PrepareDirectory(Path.Combine(cache, "coursier"));
            start.EnvironmentVariables["SM_LAUNCHER_CACHE"] = cache;
            start.EnvironmentVariables["TEMP"] = temporary;
            start.EnvironmentVariables["TMP"] = temporary;
            foreach (string variable in new[] { "CLOUDFLARE_API_TOKEN", "CLOUDFLARE_API_KEY", "CLOUDFLARE_EMAIL", "CLOUDFLARE_ACCOUNT_ID", "CF_API_TOKEN", "CF_API_KEY", "CF_EMAIL" })
                start.EnvironmentVariables.Remove(variable);
            using (Process process = Process.Start(start))
            {
                if (process == null) throw new IOException("The local setup did not start.");
                process.WaitForExit();
                if (process.ExitCode != 0)
                    throw new IOException("The local setup stopped. See the message above, then open Scholar Finder again.");
            }
            if (openBrowser)
            {
                if (!openLive && !TryEnableWebsiteLink(appRoot))
                    MessageBox.Show("تعذّر تفعيل زر البث في الموقع. يمكنك فتح خريطة المنح باستخدام هذا المشغّل.",
                        "خريطة المنح", MessageBoxButtons.OK, MessageBoxIcon.Information,
                        MessageBoxDefaultButton.Button1, MessageBoxOptions.RightAlign | MessageBoxOptions.RtlReading);
                using (Process browser = Process.Start(new ProcessStartInfo(BrowserAddress(openLive)) { UseShellExecute = true })) { }
            }
        }
    }

    private static string BrowserAddress(bool openLive)
    {
        return openLive ? LocalAddress + "#live" : LocalAddress;
    }

    private static bool TryEnableWebsiteLink(string appRoot)
    {
        try
        {
            if (!CanRegisterProtocol(Registry.CurrentUser) || !CanRegisterProtocol(Registry.LocalMachine))
                return false;

            string launcher = PersistProtocolLauncher(appRoot, Assembly.GetExecutingAssembly().Location);
            using (RegistryKey protocol = Registry.CurrentUser.CreateSubKey(ProtocolKey))
            {
                if (protocol == null || (!IsOwnedProtocol(protocol) && (protocol.ValueCount != 0 || protocol.SubKeyCount != 0)))
                    throw new IOException("The website link is already registered.");

                protocol.SetValue(ProtocolOwner, "1", RegistryValueKind.String);
                protocol.SetValue("", "URL:Scholar Finder", RegistryValueKind.String);
                protocol.SetValue("URL Protocol", "", RegistryValueKind.String);
                using (RegistryKey command = protocol.CreateSubKey(@"shell\open\command"))
                {
                    if (command == null) return false;
                    command.SetValue("", ProtocolCommand(launcher), RegistryValueKind.String);
                }
            }
            return true;
        }
        catch (IOException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
        catch (SecurityException) { return false; }
    }

    private static bool CanRegisterProtocol(RegistryKey hive)
    {
        using (RegistryKey existing = hive.OpenSubKey(ProtocolKey))
            return existing == null || IsOwnedProtocol(existing);
    }

    private static bool IsOwnedProtocol(RegistryKey key)
    {
        return Object.Equals(key.GetValue(ProtocolOwner), "1");
    }

    private static string ProtocolCommand(string launcher)
    {
        return "\"" + launcher + "\" \"%1\"";
    }

    private static string PersistProtocolLauncher(string appRoot, string source)
    {
        string hash;
        using (Stream contents = File.OpenRead(source)) hash = Checksum(contents);
        string launchers = PrepareDirectory(Path.Combine(appRoot, "tools", "launchers"));
        string folder = PrepareDirectory(Path.Combine(launchers, hash));
        string launcher = Path.Combine(folder, "ScholarFinderLauncher.exe");
        RefuseReparsePoint(launcher);
        if (!File.Exists(launcher))
        {
            string staging = Path.Combine(folder, ".launcher-" + Guid.NewGuid().ToString("N"));
            try
            {
                File.Copy(source, staging);
                VerifyLauncherCopy(staging, hash);
                File.Move(staging, launcher);
            }
            finally { if (File.Exists(staging)) File.Delete(staging); }
        }
        VerifyLauncherCopy(launcher, hash);
        return launcher;
    }

    private static void VerifyLauncherCopy(string path, string hash)
    {
        using (Stream copy = File.OpenRead(path))
            if (!String.Equals(Checksum(copy), hash, StringComparison.Ordinal))
                throw new IOException("The installed website launcher could not be verified.");
    }

    private static string ResolveAppRoot(string settingsRoot)
    {
        string settings = Path.Combine(settingsRoot, LocationFile);
        RefuseReparsePoint(settings);
        if (File.Exists(settings))
        {
            string[] saved = File.ReadAllLines(settings);
            Guid owner;
            if (saved.Length != 2 || !Guid.TryParseExact(saved[1], "N", out owner))
                throw new IOException("The saved Scholar Finder install location is invalid.");
            string root = LocalFolder(saved[0]);
            string marker = Path.Combine(root, OwnerMarker);
            RequireFile(marker);
            if (File.ReadAllText(marker).Trim() != saved[1])
                throw new IOException("The saved Scholar Finder folder belongs to a different installation.");
            return root;
        }

        string releases = Path.Combine(settingsRoot, "releases");
        RefuseReparsePoint(releases);
        if (Directory.Exists(releases) && Directory.GetFileSystemEntries(releases).Length > 0)
            return settingsRoot;
        if (DriveFor(settingsRoot).AvailableFreeSpace >= MinimumSetupSpace)
            return settingsRoot;

        using (var chooser = new FolderBrowserDialog())
        {
            chooser.Description = "مساحة القرص قليلة. اختر مجلدًا على قرص محلي به " + MinimumSetupGiB + " غيغابايت على الأقل. سننشئ داخله مجلد ScholarFinder.";
            while (chooser.ShowDialog() == DialogResult.OK)
            {
                try
                {
                    string parent = LocalFolder(chooser.SelectedPath);
                    if (DriveFor(parent).AvailableFreeSpace < MinimumSetupSpace)
                        throw new IOException("اختر قرصًا به " + MinimumSetupGiB + " غيغابايت على الأقل.");
                    string target = Path.Combine(parent, "ScholarFinder");
                    if (Directory.Exists(target) || File.Exists(target))
                        throw new IOException("يوجد مجلد بهذا الاسم بالفعل. اختر مكانًا آخر.");

                    string token = Guid.NewGuid().ToString("N");
                    string staging = PrepareDirectory(Path.Combine(parent, ".scholar-finder-new-" + token));
                    File.WriteAllText(Path.Combine(staging, OwnerMarker), token);
                    Directory.Move(staging, target);
                    using (var writer = new StreamWriter(new FileStream(settings, FileMode.CreateNew)))
                    {
                        writer.WriteLine(target);
                        writer.WriteLine(token);
                    }
                    return target;
                }
                catch (Exception error)
                {
                    MessageBox.Show(error.Message, "خريطة المنح", MessageBoxButtons.OK, MessageBoxIcon.Warning,
                        MessageBoxDefaultButton.Button1, MessageBoxOptions.RightAlign | MessageBoxOptions.RtlReading);
                }
            }
        }
        return null;
    }

    private static string LocalFolder(string path)
    {
        if (String.IsNullOrEmpty(path) || !Path.IsPathRooted(path))
            throw new IOException("اختر مجلدًا على قرص محلي.");
        string folder = Path.GetFullPath(path);
        if (!Directory.Exists(folder) || DriveFor(folder).DriveType != DriveType.Fixed)
            throw new IOException("اختر مجلدًا موجودًا على قرص محلي ثابت.");
        for (DirectoryInfo current = new DirectoryInfo(folder); current != null; current = current.Parent)
            RefuseReparsePoint(current.FullName);
        return folder;
    }

    private static DriveInfo DriveFor(string path)
    {
        return new DriveInfo(Path.GetPathRoot(path));
    }

    private static string InstallProject(string installs)
    {
        using (Stream project = OpenResource(ProjectResource))
        {
            string hash = VerifyProject(project);
            string location = Path.Combine(installs, hash.Substring(0, 20));
            string launcher = ProjectLaunchEntry.Replace('/', Path.DirectorySeparatorChar);
            if (!Directory.Exists(location))
            {
                Console.WriteLine("Preparing this release. Existing releases and local data are kept.");
                InstallArchive(project, location, hash, launcher);
            }
            CheckInstallation(location, hash, launcher);
            return Path.Combine(location, "scholar-finder");
        }
    }

    private static Stream OpenResource(string name)
    {
        Stream project = Assembly.GetExecutingAssembly().GetManifestResourceStream(name);
        if (project == null) throw new IOException("This launcher does not contain a Scholar Finder release.");
        return project;
    }

    private static string VerifyProject(Stream project)
    {
        string hash = Checksum(project);
        using (var expected = new StreamReader(OpenResource(ProjectChecksumResource)))
            if (!expected.ReadToEnd().Trim().Equals(hash, StringComparison.OrdinalIgnoreCase))
                throw new IOException("The embedded Scholar Finder release does not match its checksum.");

        using (var archive = new ZipArchive(project, ZipArchiveMode.Read, true))
            if (archive.GetEntry(ProjectLaunchEntry) == null)
                throw new IOException("The embedded Scholar Finder release is missing its setup script.");

        project.Position = 0;
        return hash;
    }

    private static string PowerShellPolicyArgument(string powerShell)
    {
        var command = new ProcessStartInfo(powerShell,
            "-NoProfile -NonInteractive -Command \"Get-ExecutionPolicy -List | ForEach-Object { [string]$_.ExecutionPolicy }; [string](Get-ExecutionPolicy)\"");
        command.UseShellExecute = false;
        command.RedirectStandardOutput = true;
        using (Process process = Process.Start(command))
        {
            if (process == null) throw new IOException("PowerShell did not start.");
            string policy = process.StandardOutput.ReadToEnd().Trim();
            process.WaitForExit();
            if (process.ExitCode != 0) throw new IOException("PowerShell could not read its execution policy.");
            return ChoosePolicyArgument(policy.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries));
        }
    }

    private static string ChoosePolicyArgument(string[] policies)
    {
        if (policies.Length != 6) throw new IOException("PowerShell did not return its policy settings.");
        string effective = policies[5];
        bool allUndefined = true;
        for (int index = 0; index < 5; index++)
            allUndefined &= policies[index].Equals("Undefined", StringComparison.OrdinalIgnoreCase);

        if (effective.Equals("Restricted", StringComparison.OrdinalIgnoreCase) && allUndefined)
            // With no configured policy, enable locally installed scripts for this child only.
            return "-ExecutionPolicy RemoteSigned ";
        if (effective.Equals("Restricted", StringComparison.OrdinalIgnoreCase) ||
            effective.Equals("AllSigned", StringComparison.OrdinalIgnoreCase))
            throw new IOException("This computer's PowerShell policy does not allow the unsigned setup script. Use the saved website or the Docker setup if available.");
        return "";
    }

    private static string EnsureTool(string runtimes, string name, string address, string hash, string executable)
    {
        string path = Path.Combine(runtimes, name);
        if (!Directory.Exists(path))
        {
            Console.WriteLine("Downloading " + name + "...");
            string download = Path.Combine(runtimes, ".download-" + Guid.NewGuid().ToString("N"));
            try
            {
                using (FileStream file = new FileStream(download, FileMode.CreateNew, FileAccess.ReadWrite, FileShare.None))
                {
                    try { Download(new Uri(address), file); }
                    catch (WebException error)
                    {
                        throw new IOException("Could not download " + name + " (" + error.Status + "). Check your internet connection and open Scholar Finder again.", error);
                    }
                    if (!Checksum(file).Equals(hash, StringComparison.OrdinalIgnoreCase))
                        throw new IOException("The download for " + name + " did not match its official checksum.");
                    InstallArchive(file, path, hash, executable);
                }
            }
            finally { if (File.Exists(download)) File.Delete(download); }
        }
        CheckInstallation(path, hash, executable);
        return Path.Combine(path, executable);
    }

    private static void Download(Uri uri, Stream destination)
    {
        ServicePointManager.SecurityProtocol = SecurityProtocolType.SystemDefault;
        for (int redirects = 0; redirects < 6; redirects++)
        {
            if (uri.Scheme != Uri.UriSchemeHttps) throw new IOException("The runtime download must use HTTPS.");
            var request = (HttpWebRequest)WebRequest.Create(uri);
            request.AllowAutoRedirect = false;
            request.Timeout = 120000;
            request.ReadWriteTimeout = 60000;
            request.UserAgent = "ScholarFinder-Launcher";
            using (var response = (HttpWebResponse)request.GetResponse())
            {
                int status = (int)response.StatusCode;
                if (status >= 300 && status < 400 && response.Headers["Location"] != null)
                {
                    uri = new Uri(uri, response.Headers["Location"]);
                    continue;
                }
                if (status != 200 || response.ContentLength > MaxDownloadBytes)
                    throw new IOException("The runtime download is unavailable or too large.");
                using (Stream input = response.GetResponseStream())
                {
                    if (input == null) throw new IOException("The runtime download was empty.");
                    byte[] buffer = new byte[65536];
                    long total = 0;
                    int read;
                    while ((read = input.Read(buffer, 0, buffer.Length)) != 0)
                    {
                        total += read;
                        if (total > MaxDownloadBytes) throw new IOException("The runtime download is too large.");
                        destination.Write(buffer, 0, read);
                    }
                }
                return;
            }
        }
        throw new IOException("The runtime download redirected too many times.");
    }

    private static void InstallArchive(Stream zip, string location, string hash, string requiredFile)
    {
        string staging = PrepareDirectory(Path.Combine(Path.GetDirectoryName(location), ".prepare-" + Guid.NewGuid().ToString("N")));
        string root = Path.GetFullPath(staging) + Path.DirectorySeparatorChar;
        try
        {
            long total = 0;
            using (var archive = new ZipArchive(zip, ZipArchiveMode.Read, true))
            {
                foreach (ZipArchiveEntry entry in archive.Entries)
                {
                    total += entry.Length;
                    if (total > MaxExtractedBytes) throw new IOException("This archive is too large to extract.");
                    string name = entry.FullName;
                    if (name.IndexOfAny(new[] { ':', '\\' }) >= 0 || Path.IsPathRooted(name) || InvalidArchiveSegments(name))
                        throw new IOException("This archive contains an invalid path.");
                    string target = Path.GetFullPath(Path.Combine(root, name.Replace('/', Path.DirectorySeparatorChar)));
                    if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase))
                        throw new IOException("This archive contains a path outside Scholar Finder.");
                    if (entry.Name.Length == 0)
                    {
                        Directory.CreateDirectory(target);
                        continue;
                    }
                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                    using (Stream input = entry.Open())
                    using (var output = new FileStream(target, FileMode.CreateNew)) input.CopyTo(output);
                }
            }
            RequireFile(Path.Combine(staging, requiredFile));
            using (var marker = new StreamWriter(new FileStream(Path.Combine(staging, ".scholar-finder-install"), FileMode.CreateNew)))
                marker.Write(hash);
            Directory.Move(staging, location);
        }
        catch
        {
            // Any partial files belong to this unique, empty-on-entry staging directory.
            try { if (Directory.Exists(staging)) Directory.Delete(staging, true); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
            throw;
        }
    }

    private static bool InvalidArchiveSegments(string name)
    {
        foreach (string segment in name.TrimEnd('/').Split('/'))
            if (segment.Length == 0 || segment != segment.TrimEnd(' ', '.') ||
                segment.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0) return true;
        return false;
    }

    private static string PrepareDirectory(string path)
    {
        RefuseReparsePoint(path);
        return Directory.CreateDirectory(path).FullName;
    }

    private static void CheckInstallation(string root, string hash, string requiredFile)
    {
        RefuseReparsePoint(root);
        string marker = Path.Combine(root, ".scholar-finder-install");
        RequireFile(marker);
        if (!File.ReadAllText(marker).Equals(hash, StringComparison.OrdinalIgnoreCase))
            throw new IOException("The Scholar Finder install folder contains different files. Its contents were kept.");
        RequireFile(Path.Combine(root, requiredFile));
    }

    private static void RequireFile(string path)
    {
        RefuseReparsePoint(path);
        if (!File.Exists(path)) throw new IOException("Missing expected file: " + Path.GetFileName(path));
    }

    private static void RefuseReparsePoint(string path)
    {
        if ((File.Exists(path) || Directory.Exists(path)) &&
            (File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
            throw new IOException("Scholar Finder cannot use a linked install or tool path.");
    }

    private static string Checksum(Stream stream)
    {
        stream.Position = 0;
        using (SHA256 sha = SHA256.Create())
        {
            string hash = BitConverter.ToString(sha.ComputeHash(stream)).Replace("-", "").ToLowerInvariant();
            stream.Position = 0;
            return hash;
        }
    }
}
