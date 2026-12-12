# Scholar Finder on Cloudflare Pages

The Pages build serves a saved catalogue and a ZIP of the project source from the same site. Explore, Insights, and Sources use the saved data. The separate saved catalogue button starts with all listing statuses. The Live page opens the installed Windows app, where the original live stream and personalization run.

## Run locally from the site

Open **حمّل وشغّل محليًا** and download the Windows launcher. Open it and confirm setup. It downloads verified portable dependencies for the current user, starts the services on loopback, then opens the local application in the default browser. The first setup requires internet access. The launcher is unsigned, so Windows may block it on some machines. The download page also has the source ZIP and manual setup for Windows and Docker Compose.

After running the current launcher once, click **افتح البث على جهازك** on the website to start the installed app and open Live when it is ready. This also works after a restart. Allow the browser to open Scholar Finder if prompted. If you installed an older launcher, run the current one once to enable automatic updates and connect the website button.

The launcher checks GitHub's `main` branch at startup. GitHub Actions publishes a Windows build tied to each commit. When an update is ready, the launcher verifies its checksums, prepares it alongside the installed copy, then switches local services to the new release. If GitHub is unreachable or the build is pending, the installed release opens and the launcher checks again on the next launch. The Windows build and its update checks use the public GitHub repository and the Scholar Finder Pages download. They require no Cloudflare credentials.

To reconnect the website button without starting services, run `.\scholar-finder-windows.exe --enable-live` in PowerShell. To update and start an existing installation without opening a browser tab, run `.\scholar-finder-windows.exe --update-installed`.

The launcher uses `%LOCALAPPDATA%\ScholarFinder` by default. If there is too little space for a new setup, it asks the visitor to choose a local folder on a drive with at least 4 GiB available. Updates reuse the existing data and runtime tools while keeping separate source checkouts. To stop the running Windows app, click **إيقاف** in the local site's header and confirm. The collected data and checkpoints stay on disk.

## Deploy the site

Build from the reviewed Git commit with Node.js 24 and Git installed. Build on x64 Windows with the .NET Framework compiler to include the launcher. On other platforms the download page offers the source ZIP and manual setup.

```powershell
npm --prefix frontend ci
npm --prefix frontend run test:pages
npm --prefix frontend run build:pages
```

The Cloudflare account owner can create a dedicated Pages project using [Direct Upload](https://developers.cloudflare.com/pages/get-started/direct-upload/) and upload `frontend/dist-pages`. For updates, upload a new production deployment to the same project. GitHub collaborators submit changes through pull requests. The owner builds and uploads from their own session, so collaborators need access only to the repository.

The Pages build writes to `frontend/dist-pages` and produces `/data/catalogue.json`, `/downloads/scholar-finder.zip`, and, on Windows, `/downloads/scholar-finder-windows.exe`. It checks the Pages size limit and verifies the release embedded in the launcher. The ZIP uses the Git commit being built and skips runtime directories, `.env` files other than the root `.env.example`, and common credential and private-key filenames. The regular `npm run build` writes `frontend/dist` for the local Scala server.

## Refresh the public catalogue

1. Run the ordinary [local project](operations.md) with its live Scala catalogue. Let the collector finish and then confirm Spark has stored its updates. The local API must be healthy and serving the intended catalogue.
2. Export the public fields from the repository root.

   ```powershell
   npm --prefix frontend run catalogue:export
   ```

   Pass a different loopback API origin after `--` when running locally on another port. For the default Docker Compose setup, that's `npm --prefix frontend run catalogue:export -- http://127.0.0.1:8080`.
3. Review `data/pages-catalogue.json` before committing it. Check the listing count, source coverage, and changes to official links and deadlines. The exporter reads only the healthy local live Scala API, compares two full paginated reads, and replaces the candidate only after both agree. It retains source links, dated evidence, and factual listing fields. Long source excerpts, profile data, and internal event metadata are excluded.
4. Open a GitHub pull request with the refreshed file. After it is reviewed and merged, the Cloudflare account owner runs `npm --prefix frontend run build:pages` from that commit and uploads `frontend/dist-pages` from their private Cloudflare session. Check the updated date, a listing detail, and the download on the deployed site. To undo a bad refresh, roll back from the Pages deployments screen and revert the catalogue commit on GitHub.

Until the first reviewed refresh, the Pages build verifies `data/sample.jsonl` against its historical manifest and uses that snapshot. Refreshes use `data/pages-catalogue.json` and its recorded SHA-256. The historical inputs remain available for replay and reproducible benchmark runs.
