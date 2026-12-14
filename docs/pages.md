# Scholar Finder on Cloudflare Pages

The Pages build serves a saved catalogue and a ZIP of the project source from the same site. Explore, Insights, and Sources use the saved data. The separate saved catalogue button starts with all listing statuses. Live opens the installed Windows app or connects to a running Linux app.

## Run locally from the site

### Linux

Install Python 3 and Docker with Compose v2. Make sure your user can run Docker locally. Select **Linux** on **حمّل وشغّل محليًا**, download the launcher and open a terminal in the download folder.

```sh
python3 scholar-finder-linux.py
```

The first launch verifies the project ZIP against the SHA-256 digest published on Pages, builds the containers and opens [Scholar Finder](http://127.0.0.1:8080/) when the API responds. Run the same command again to check for a new Pages release. An unchanged release reuses the local files and Docker images. If the update check fails, the launcher tries the previous installation. The website's Live link opens the running app on port 8080.

Press **Enter** in the terminal to stop, or run `python3 scholar-finder-linux.py --stop` from a second terminal. Docker keeps MongoDB, Kafka and checkpoints in volumes for the `scholar-finder-linux` project. This installation stores its data locally. Publishing the shared catalogue requires an approved Windows installation. Logs are in `~/.local/share/scholar-finder/` or `$XDG_DATA_HOME/scholar-finder/`.

### Windows

Open **حمّل وشغّل محليًا** and download the Windows launcher. Open it and confirm setup. It downloads verified portable dependencies for the current user, starts the services on loopback, then opens the local application in the default browser. The first setup requires internet access. The launcher is unsigned, so Windows may block it on some machines. The download page also has the source ZIP and manual setup for Windows and Docker Compose.

After running the current launcher once, click **افتح البث على جهازك** on the website to start the installed app and open Live when it is ready. This also works after a restart. Allow the browser to open Scholar Finder if prompted. If you installed an older launcher, run the current one once to enable automatic updates and connect the website button.

The launcher checks GitHub's `main` branch at startup. GitHub Actions publishes a Windows build tied to each commit. When an update is ready, the launcher verifies its checksums, prepares it alongside the installed copy, then switches local services to the new release. If GitHub is unreachable or the build is pending, the installed release opens and the launcher checks again on the next launch. The Windows build and its update checks use the public GitHub repository and the Scholar Finder Pages download. They require no Cloudflare credentials.

To reconnect the website button without starting services, run `.\scholar-finder-windows.exe --enable-live` in PowerShell. To update and start an existing installation without opening a browser tab, run `.\scholar-finder-windows.exe --update-installed`.

The launcher uses `%LOCALAPPDATA%\ScholarFinder` by default. If there is too little space for a new setup, it asks the visitor to choose a local folder on a drive with at least 4 GiB available. Updates reuse the existing data and runtime tools while keeping separate source checkouts. To stop the running Windows app, click **إيقاف** in the local site's header and confirm. The collected data and checkpoints stay on disk.

## Save and stop

Choose **إيقاف** then **حفظ وإيقاف** in the local Windows app. Closing a browser tab leaves the services running. The confirmation closes immediately. Wait for the final screen to see whether the save reached Pages.

The API reads the unfiltered catalogue twice and checks the two reads agree. It saves the public fields and source activity as `saved-catalogue.json` in the launcher's persistent state directory. An approved PC can publish that snapshot. The shared catalogue keeps newer listings and IDs absent from the upload. Source counts and windows describe a recorded collection on one PC. Reload the hosted page or switch back to its tab to see changes. If publication fails, save again on the next run. A save failure does not delete the database or checkpoints.

### Approve a teammate

1. Have the teammate run the updated Windows app and choose **حفظ وإيقاف**. They send you only the **رمز اعتماد الجهاز** shown on the final screen. Verify it with them directly.
2. As owner, open the **scholar-finder-catalogue** database in Cloudflare D1. In the **publishers** table, add one row with that 64-character code in the **device** column. To revoke a device, delete only its row. There is no need to redeploy.
3. On the next save the approved device can update the catalogue for everyone. Approve only trusted people who can edit the public listing data.

The code is a SHA-256 fingerprint. The random device secret stays encrypted for the Windows user in `catalogue.device` and is used only for authenticated requests to the Scholar Finder endpoint. Never share that file or Cloudflare credentials. The upload excludes profiles, raw errors, service configuration, private event fields and long source excerpts.

## Deploy the site

Build from the reviewed Git commit with Node.js 24 and Git installed. All platforms include the Linux launcher, its checksum manifest and the source ZIP. Build on x64 Windows with the .NET Framework compiler to include the Windows launcher.

```powershell
npm --prefix frontend ci
npm --prefix frontend run test:pages
npm --prefix frontend run build:pages
```

Deploy from the repository root so Wrangler includes `functions/api/catalogue.js`. For a fresh project, create a dedicated D1 database, apply `scripts/catalogue.sql` once, and bind it to production as `CATALOGUE`. Keep account settings and the real database ID in your private deployment configuration. Use the existing project binding for subsequent releases.

```powershell
npx wrangler pages deploy frontend/dist-pages --project-name scholar-finder --branch main
```

Only `/api/catalogue` uses a Pages Function. It checks publisher approval before uploads and again when replacing a revision. Concurrent changes cause a conflict instead of a lost update. The single public document has a 1,850,000-byte limit. If it grows past that limit, split storage into smaller records before publishing more. A Pages rollback does not revert D1.

The Pages build writes to `frontend/dist-pages` and produces `/data/catalogue.json`, `/downloads/scholar-finder.zip`, and, on Windows, `/downloads/scholar-finder-windows.exe`. It checks the Pages size limit and verifies the release embedded in the launcher. The ZIP uses the Git commit being built and skips runtime directories, `.env` files other than the root `.env.example`, and common credential and private-key filenames. The regular `npm run build` writes `frontend/dist` for the local Scala server.

## Refresh the static fallback

The published service reads D1 first. The following manual process updates the fallback when the shared service is unavailable.

1. Run the ordinary [local project](operations.md) with its live Scala catalogue. Let the collector finish and then confirm Spark has stored its updates. The local API must be healthy and serving the intended catalogue.
2. Export the public fields from the repository root.

   ```powershell
   npm --prefix frontend run catalogue:export
   ```

   Pass a different loopback API origin after `--` when running locally on another port. For the default Docker Compose setup, that's `npm --prefix frontend run catalogue:export -- http://127.0.0.1:8080`.
3. Review `data/pages-catalogue.json` before committing it. Check the listing count, source coverage, and changes to official links and deadlines. The exporter reads only the healthy local live Scala API, compares two full paginated reads, and replaces the candidate only after both agree. It retains source links, dated evidence, and factual listing fields. Long source excerpts, profile data, and internal event metadata are excluded.
4. Open a GitHub pull request with the refreshed file. After it is reviewed and merged, the Cloudflare account owner runs `npm --prefix frontend run build:pages` from that commit and deploys from the repository root as described above. Check the updated date, a listing detail, and the download on the deployed site. To undo a bad refresh, roll back from the Pages deployments screen and revert the catalogue commit on GitHub.

Until the first reviewed refresh, the Pages build verifies `data/sample.jsonl` against its historical manifest and uses that snapshot. Refreshes use `data/pages-catalogue.json` and its recorded SHA-256. The historical inputs remain available for replay and reproducible benchmark runs.
