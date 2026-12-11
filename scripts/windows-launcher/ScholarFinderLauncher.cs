using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security;
using System.Security.Cryptography;
using System.Windows.Forms;
using Microsoft.Win32;

[assembly: AssemblyTitle("Scholar Finder Launcher")]
[assembly: AssemblyProduct("Scholar Finder")]
[assembly: AssemblyDescription("Starts Scholar Finder locally after confirmation")]
[assembly: System.Runtime.Versioning.TargetFramework(".NETFramework,Version=v4.7.2")]

internal static partial class ScholarFinderLauncher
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
    private const string InstallMarker = ".scholar-finder-install";
    private const string SetupMarker = @".runtime\launcher-setup.complete";
    private const string LiveLink = "scholarfinder://live";
    private const string LocalAddress = "http://127.0.0.1:8000/";
    private const string ProtocolKey = @"Software\Classes\scholarfinder";
    private const string ProtocolOwner = "ScholarFinderLauncher";
    private const string ProtocolReleaseId = "ScholarFinderReleaseId";

    [DllImport("shell32.dll")]
    private static extern void SHChangeNotify(int eventId, uint flags, IntPtr item1, IntPtr item2);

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
        if (args.Length == 1 && args[0] == "--enable-live")
        {
            try
            {
                EnableLiveForExistingInstall(UserSettingsDirectory());
                Console.WriteLine("The website Live link is enabled for the installed Scholar Finder release.");
                return 0;
            }
            catch (Exception error)
            {
                Console.Error.WriteLine(error.Message);
                return 1;
            }
        }
        if (args.Length == 1 && args[0] == "--update-installed")
        {
            try
            {
                return RunSetup(UserSettingsDirectory(), false, false, true) ? 0 : 1;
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
                "يتحقق المشغّل من التحديثات عند التشغيل.",
            "خريطة المنح", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
            MessageBoxDefaultButton.Button2, MessageBoxOptions.RightAlign | MessageBoxOptions.RtlReading);
        if (consent != DialogResult.Yes) return 0;

        Console.WriteLine("Scholar Finder - Run locally");
        Console.WriteLine("Leave this window open while the local app starts.");

        try
        {
            RunSetup(UserSettingsDirectory(), true, openLive, false);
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

    private static string UserSettingsDirectory()
    {
        string localData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (String.IsNullOrEmpty(localData)) throw new IOException("Windows did not provide a local application data folder.");
        return Path.Combine(localData, "ScholarFinder");
    }

    private static bool IsLiveLink(string value)
    {
        return String.Equals(value, LiveLink, StringComparison.OrdinalIgnoreCase) ||
            String.Equals(value, LiveLink + "/", StringComparison.OrdinalIgnoreCase);
    }

    private static bool RunSetup(string settingsDirectory, bool openBrowser, bool openLive, bool updateOnly)
    {
        bool requireInstall = openLive || updateOnly;
        string settingsRoot = requireInstall ? LocalFolder(settingsDirectory) : PrepareDirectory(settingsDirectory);

        using (FileStream installLock = OpenSetupLock(settingsRoot))
        {
            string appRoot = requireInstall ? ExistingAppRoot(settingsRoot) : ResolveAppRoot(settingsRoot);
            if (appRoot == null) return false;
            string installs = Path.Combine(appRoot, "releases");
            string previous = FindInstalledCheckout(installs);
            if (requireInstall && previous == null)
                throw new IOException("Run the Scholar Finder launcher once to finish the local setup.");
            string runtimes = Path.Combine(appRoot, "tools");
            RefuseReparsePoint(runtimes);
            string powerShell = EnsureTool(PrepareDirectory(runtimes), PowerShellDirectory, PowerShellUrl, PowerShellChecksum, "pwsh.exe");
            string policyArgument = PowerShellPolicyArgument(powerShell);
            string nodeEntry = Path.Combine(NodeDirectory, "node.exe");
            string node = EnsureTool(runtimes, NodeDirectory, NodeUrl, NodeChecksum, nodeEntry);
            string nodeHome = Path.GetDirectoryName(node);
            RequireFile(Path.Combine(nodeHome, "npm.cmd"));

            string cache = PrepareDirectory(Path.Combine(appRoot, "cache"));
            PublishedUpdate update = TryPreparePublishedUpdate(appRoot, cache, installs, previous);
            string checkout = update == null ? previous ?? InstallProject(PrepareDirectory(installs)) : update.Checkout;
            bool startedUpdate = update != null;
            string previousCheckout = String.Equals(checkout, previous, StringComparison.OrdinalIgnoreCase) ? null : previous;
            if (!LaunchCheckout(powerShell, policyArgument, nodeHome, cache, checkout, previousCheckout))
            {
                if (previousCheckout == null)
                    throw new IOException("The local setup stopped. See the message above, then open Scholar Finder again.");
                Console.WriteLine("The update could not start. Reopening the previously installed release.");
                checkout = previousCheckout;
                startedUpdate = false;
                if (!LaunchCheckout(powerShell, policyArgument, nodeHome, cache, checkout, null))
                    throw new IOException("Scholar Finder could not restart. See the local logs and launch it again.");
            }

            if (startedUpdate)
                Console.WriteLine("Running Scholar Finder from main: " + update.Commit);
            bool websiteLinkEnabled = FindRegisteredCheckout(installs) != null;
            if (startedUpdate || !websiteLinkEnabled)
            {
                string launcher = startedUpdate ? update.Launcher : Assembly.GetExecutingAssembly().Location;
                websiteLinkEnabled = TryEnableWebsiteLink(appRoot, ReleaseId(checkout), launcher);
                if (!websiteLinkEnabled)
                    Console.Error.WriteLine("The website Live link could not be refreshed. You can still open this launcher directly.");
            }
            if (openBrowser)
            {
                using (Process browser = Process.Start(new ProcessStartInfo(BrowserAddress(openLive)) { UseShellExecute = true })) { }
            }
            return !updateOnly || (startedUpdate && websiteLinkEnabled);
        }
    }

    private static bool LaunchCheckout(string powerShell, string policyArgument, string nodeHome, string cache,
        string checkout, string previous)
    {
        Console.WriteLine("Starting Scholar Finder on this computer...");
        string arguments = "-File \"" + Path.Combine(checkout, "scripts", "Launch-Local.ps1") + "\" -NoBrowser";
        if (previous != null) arguments += " -PreviousCheckout \"" + previous + "\"";
        var start = new ProcessStartInfo(powerShell, "-NoProfile " + policyArgument + arguments);
        start.UseShellExecute = false;
        start.WorkingDirectory = checkout;
        start.EnvironmentVariables["PATH"] = nodeHome + Path.PathSeparator + start.EnvironmentVariables["PATH"];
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
            return process.ExitCode == 0;
        }
    }

    private static FileStream OpenSetupLock(string settingsRoot)
    {
        string lockPath = Path.Combine(settingsRoot, "setup.lock");
        RefuseReparsePoint(lockPath);
        return new FileStream(lockPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
    }

    private static string ExistingAppRoot(string settingsRoot)
    {
        return ReadConfiguredAppRoot(settingsRoot) ?? LocalFolder(settingsRoot);
    }

    private static void EnableLiveForExistingInstall(string settingsDirectory)
    {
        if (!Directory.Exists(settingsDirectory))
            throw new IOException("Run the Scholar Finder launcher to finish setup before enabling its Live link.");
        string settingsRoot = LocalFolder(settingsDirectory);
        using (FileStream installLock = OpenSetupLock(settingsRoot))
        {
            string appRoot = ExistingAppRoot(settingsRoot);
            string checkout = FindInstalledCheckout(Path.Combine(appRoot, "releases"));
            if (checkout == null)
                throw new IOException("Run the Scholar Finder launcher to finish setup before enabling its Live link.");
            if (!TryEnableWebsiteLink(appRoot, ReleaseId(checkout), Assembly.GetExecutingAssembly().Location))
                throw new IOException("The website Live link could not be registered for this Windows user.");
        }
    }

    private static string ReleaseId(string checkout)
    {
        return Path.GetFileName(Path.GetDirectoryName(checkout));
    }

    private static string FindInstalledCheckout(string installs)
    {
        return FindRegisteredCheckout(installs) ?? FindLatestCompletedCheckout(installs);
    }

    private static string FindRegisteredCheckout(string installs)
    {
        RefuseReparsePoint(installs);
        using (RegistryKey protocol = Registry.CurrentUser.OpenSubKey(ProtocolKey))
        {
            string releaseId = protocol != null && IsOwnedProtocol(protocol) ?
                protocol.GetValue(ProtocolReleaseId, null, RegistryValueOptions.DoNotExpandEnvironmentNames) as string : null;
            return CompletedCheckout(installs, releaseId);
        }
    }

    private static string FindLatestCompletedCheckout(string installs)
    {
        RefuseReparsePoint(installs);
        if (!Directory.Exists(installs)) return null;
        string latest = null;
        DateTime latestSetup = DateTime.MinValue;
        foreach (string release in Directory.EnumerateDirectories(installs))
        {
            string checkout = CompletedCheckout(installs, Path.GetFileName(release));
            if (checkout == null) continue;
            DateTime setup = File.GetLastWriteTimeUtc(Path.Combine(checkout, SetupMarker));
            if (latest == null || setup > latestSetup || (setup == latestSetup && String.CompareOrdinal(checkout, latest) > 0))
            {
                latest = checkout;
                latestSetup = setup;
            }
        }
        return latest;
    }

    private static bool IsLowerHex(string value, int length)
    {
        if (value == null || value.Length != length) return false;
        foreach (char ch in value)
            if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f'))) return false;
        return true;
    }

    private static string CompletedCheckout(string installs, string releaseId)
    {
        if (!IsLowerHex(releaseId, 20)) return null;
        string release = Path.Combine(installs, releaseId);
        try
        {
            RefuseReparsePoint(release);
            string marker = Path.Combine(release, InstallMarker);
            RequireFile(marker);
            if (new FileInfo(marker).Length != 64) return null;
            string hash = File.ReadAllText(marker);
            if (!IsLowerHex(hash, 64) || !hash.StartsWith(releaseId, StringComparison.Ordinal)) return null;

            string checkout = Path.Combine(release, "scholar-finder");
            RefuseReparsePoint(checkout);
            foreach (string relative in new[] { "scripts", ".runtime", "target", "frontend", @"frontend\dist" })
                RefuseReparsePoint(Path.Combine(checkout, relative));
            RequireFile(Path.Combine(checkout, SetupMarker));
            foreach (string relative in new[] { @"scripts\Launch-Local.ps1", @"scripts\Start-LocalServices.ps1",
                @"scripts\Start-Project.ps1", @"scripts\Invoke-Scala.ps1", @".runtime\java-home.txt",
                @"target\runtime-classpath.txt", @"frontend\dist\index.html" })
            {
                string path = Path.Combine(checkout, relative);
                RequireFile(path);
                if (new FileInfo(path).Length == 0) return null;
            }
            return checkout;
        }
        catch (IOException) { return null; }
        catch (UnauthorizedAccessException) { return null; }
        catch (SecurityException) { return null; }
    }

    private static string BrowserAddress(bool openLive)
    {
        return openLive ? LocalAddress + "#live" : LocalAddress;
    }

    private static bool TryEnableWebsiteLink(string appRoot, string releaseId, string source)
    {
        try
        {
            string installs = Path.Combine(appRoot, "releases");
            RefuseReparsePoint(installs);
            if (CompletedCheckout(installs, releaseId) == null ||
                !CanRegisterProtocol(Registry.CurrentUser) || !CanRegisterProtocol(Registry.LocalMachine))
                return false;

            string launcher = PersistProtocolLauncher(appRoot, source);
            using (RegistryKey protocol = Registry.CurrentUser.CreateSubKey(ProtocolKey))
            {
                if (protocol == null || (!IsOwnedProtocol(protocol) && (protocol.ValueCount != 0 || protocol.SubKeyCount != 0)))
                    throw new IOException("The website link is already registered.");

                using (RegistryKey command = protocol.CreateSubKey(@"shell\open\command"))
                {
                    if (command == null) return false;
                    string launchCommand = ProtocolCommand(launcher);
                    if (Object.Equals(command.GetValue(""), launchCommand) &&
                        Object.Equals(protocol.GetValue(ProtocolReleaseId), releaseId) && IsOwnedProtocol(protocol))
                        return true;

                    command.SetValue("", launchCommand, RegistryValueKind.String);
                }
                protocol.SetValue(ProtocolOwner, "1", RegistryValueKind.String);
                protocol.SetValue(ProtocolReleaseId, releaseId, RegistryValueKind.String);
                protocol.SetValue("", "URL:Scholar Finder", RegistryValueKind.String);
                protocol.SetValue("URL Protocol", "", RegistryValueKind.String);
            }
            // Invalidate the Shell's cached lookup after adding or updating the association.
            const int associationsChanged = 0x08000000;
            SHChangeNotify(associationsChanged, 0, IntPtr.Zero, IntPtr.Zero);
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
        string tools = PrepareDirectory(Path.Combine(appRoot, "tools"));
        string launchers = PrepareDirectory(Path.Combine(tools, "launchers"));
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

    private static string ReadConfiguredAppRoot(string settingsRoot)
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
        return null;
    }

    private static string ResolveAppRoot(string settingsRoot)
    {
        string configured = ReadConfiguredAppRoot(settingsRoot);
        if (configured != null) return configured;
        string settings = Path.Combine(settingsRoot, LocationFile);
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
            return InstallProjectArchive(installs, project, hash);
        }
    }

    private static string InstallProjectArchive(string installs, Stream project, string hash)
    {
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
        return InstalledTool(runtimes, name, hash, executable);
    }

    private static string InstalledTool(string runtimes, string name, string hash, string executable)
    {
        string path = Path.Combine(runtimes, name);
        string parent = Path.GetDirectoryName(executable);
        if (!String.IsNullOrEmpty(parent)) RefuseReparsePoint(Path.Combine(path, parent));
        CheckInstallation(path, hash, executable);
        return Path.Combine(path, executable);
    }

    private static void Download(Uri uri, Stream destination, long limit = MaxDownloadBytes, string redirectHost = null)
    {
        ServicePointManager.SecurityProtocol = SecurityProtocolType.SystemDefault;
        for (int redirects = 0; redirects < 6; redirects++)
        {
            if (uri.Scheme != Uri.UriSchemeHttps) throw new IOException("The runtime download must use HTTPS.");
            var request = (HttpWebRequest)WebRequest.Create(uri);
            request.AllowAutoRedirect = false;
            request.Timeout = redirectHost == null ? 120000 : 8000;
            request.ReadWriteTimeout = redirectHost == null ? 60000 : 8000;
            request.UserAgent = "ScholarFinder-Launcher";
            if (redirectHost != null)
            {
                request.CachePolicy = new System.Net.Cache.RequestCachePolicy(System.Net.Cache.RequestCacheLevel.NoCacheNoStore);
                request.Accept = uri.Host == "api.github.com" ? "application/vnd.github+json" : "*/*";
            }
            using (var response = (HttpWebResponse)request.GetResponse())
            {
                int status = (int)response.StatusCode;
                if (status >= 300 && status < 400 && response.Headers["Location"] != null)
                {
                    uri = new Uri(uri, response.Headers["Location"]);
                    if (redirectHost != null && (!uri.IsDefaultPort || uri.UserInfo.Length != 0 ||
                        !uri.Host.Equals(redirectHost, StringComparison.OrdinalIgnoreCase)))
                        throw new IOException("The update download redirected outside its expected host.");
                    continue;
                }
                if (status != 200 || response.ContentLength > limit)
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
                        if (total > limit) throw new IOException("The download is too large.");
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
            using (var marker = new StreamWriter(new FileStream(Path.Combine(staging, InstallMarker), FileMode.CreateNew)))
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
        string marker = Path.Combine(root, InstallMarker);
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
