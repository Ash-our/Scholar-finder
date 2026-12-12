using System;
using System.IO;
using System.Net;
using System.Runtime.Serialization;
using System.Runtime.Serialization.Json;
using System.Security;

internal static partial class ScholarFinderLauncher
{
    private const string MainRefUrl = "https://api.github.com/repos/Ash-our/Scholar-finder/git/ref/heads/main";
    private const string GitHubReleasesUrl = "https://github.com/Ash-our/Scholar-finder/releases/download/windows-";
    private const string PagesDownloadsUrl = "https://scholar-finder.pages.dev/downloads/";
    private const string GitHubAssetsHost = "release-assets.githubusercontent.com";
    private const string UpdateManifest = "windows-launcher.json";
    private const string UpdateExecutable = "scholar-finder-windows.exe";
    private const long MaxAssetBytes = 25L * 1024 * 1024;

    [DataContract]
    private sealed class BranchRef
    {
        [DataMember(Name = "ref")]
        public string Ref { get; set; }
        [DataMember(Name = "object")]
        public CommitRef Object { get; set; }
    }

    [DataContract]
    private sealed class CommitRef
    {
        [DataMember(Name = "type")]
        public string Type { get; set; }
        [DataMember(Name = "sha")]
        public string Sha { get; set; }
    }

    [DataContract]
    private sealed class ReleaseManifest
    {
        [DataMember(Name = "available")]
        public bool Available { get; set; }
        [DataMember(Name = "commit")]
        public string Commit { get; set; }
        [DataMember(Name = "launcherSha256")]
        public string LauncherHash { get; set; }
        [DataMember(Name = "packageSha256")]
        public string PackageHash { get; set; }
    }

    private sealed class PublishedUpdate
    {
        public readonly string Commit;
        public readonly string Checkout;
        public readonly string Launcher;

        public PublishedUpdate(string commit, string checkout, string launcher)
        {
            Commit = commit;
            Checkout = checkout;
            Launcher = launcher;
        }
    }

    private static PublishedUpdate TryPreparePublishedUpdate(string appRoot, string cache, string installs, string previous)
    {
        Console.WriteLine("Checking GitHub main for Scholar Finder updates...");
        try
        {
            BranchRef main = ReadUpdateJson<BranchRef>(MainRefUrl, "");
            if (main == null || main.Ref != "refs/heads/main" || main.Object == null ||
                main.Object.Type != "commit" || !IsLowerHex(main.Object.Sha, 40))
                throw new IOException("GitHub did not return a valid main commit.");

            string baseUrl = GitHubReleasesUrl + main.Object.Sha + "/";
            string redirectHost = GitHubAssetsHost;
            ReleaseManifest release;
            try
            {
                release = ReadUpdateJson<ReleaseManifest>(baseUrl + UpdateManifest, redirectHost);
            }
            catch (WebException)
            {
                // Pages can already have this exact build while its GitHub release is being published.
                baseUrl = PagesDownloadsUrl;
                redirectHost = "";
                release = ReadUpdateJson<ReleaseManifest>(baseUrl + UpdateManifest, redirectHost);
            }
            if (release == null || !release.Available || release.Commit != main.Object.Sha ||
                !IsLowerHex(release.LauncherHash, 64) || !IsLowerHex(release.PackageHash, 64))
                throw new IOException("The Windows build for the latest main commit is not available yet.");

            string launcher = FindOrDownloadUpdateLauncher(appRoot, cache, baseUrl, redirectHost, release.LauncherHash);
            string checkout = CompletedCheckout(installs, release.PackageHash.Substring(0, 20));
            if (checkout == null || File.ReadAllText(Path.Combine(Path.GetDirectoryName(checkout), InstallMarker)) != release.PackageHash)
            {
                Console.WriteLine("Preparing the latest main commit " + release.Commit.Substring(0, 12) + "...");
                using (var package = new MemoryStream())
                {
                    Download(new Uri(baseUrl + ProjectResource), package, MaxAssetBytes, redirectHost);
                    if (Checksum(package) != release.PackageHash)
                        throw new IOException("The Scholar Finder update did not match its expected checksum.");
                    checkout = InstallProjectArchive(PrepareDirectory(installs), package, release.PackageHash);
                }
            }
            return new PublishedUpdate(release.Commit, checkout, launcher);
        }
        catch (WebException error)
        {
            Console.Error.WriteLine("The update check could not reach GitHub or the release download (" + error.Status + ").");
        }
        catch (Exception error)
        {
            if (!(error is IOException || error is SerializationException ||
                error is UnauthorizedAccessException || error is SecurityException)) throw;
            Console.Error.WriteLine(error.Message);
        }
        Console.WriteLine(previous == null ? "Starting the release included with this launcher." : "Starting the installed release.");
        return null;
    }

    private static T ReadUpdateJson<T>(string address, string redirectHost)
    {
        using (var json = new MemoryStream())
        {
            Download(new Uri(address), json, 16384, redirectHost);
            json.Position = 0;
            return (T)new DataContractJsonSerializer(typeof(T)).ReadObject(json);
        }
    }

    private static string FindOrDownloadUpdateLauncher(string appRoot, string cache, string baseUrl, string redirectHost, string hash)
    {
        string launchers = Path.Combine(appRoot, "tools", "launchers");
        string folder = Path.Combine(launchers, hash);
        string launcher = Path.Combine(folder, "ScholarFinderLauncher.exe");
        RefuseReparsePoint(launchers);
        RefuseReparsePoint(folder);
        RefuseReparsePoint(launcher);
        if (File.Exists(launcher))
        {
            VerifyLauncherCopy(launcher, hash);
            return launcher;
        }

        string staging = Path.Combine(cache, ".launcher-download-" + Guid.NewGuid().ToString("N"));
        try
        {
            using (var download = new FileStream(staging, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                Download(new Uri(baseUrl + UpdateExecutable), download, MaxAssetBytes, redirectHost);
            VerifyLauncherCopy(staging, hash);
            return PersistProtocolLauncher(appRoot, staging);
        }
        finally
        {
            if (File.Exists(staging)) File.Delete(staging);
        }
    }
}
