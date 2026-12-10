# Scholar Finder on Cloudflare Pages

The Pages build serves a saved catalogue and a ZIP of the project source from the same site. Explore, Insights, and Sources use the saved data. The separate saved catalogue button starts with all listing statuses. Live opens the visitor's local app, where the original live stream and personalization run. The first local setup downloads its runtimes and dependencies.

## Deploy the site

Build from the reviewed Git commit with Node.js 24 and Git installed.

```powershell
npm --prefix frontend ci
npm --prefix frontend run test:pages
npm --prefix frontend run build:pages
```

The Cloudflare account owner can create a dedicated Pages project using [Direct Upload](https://developers.cloudflare.com/pages/get-started/direct-upload/) and upload `frontend/dist`. For updates, upload a new production deployment to the same project. GitHub collaborators submit changes through pull requests. The owner builds and uploads from their own session, so collaborators need access only to the repository.

The build produces `/data/catalogue.json` and `/downloads/scholar-finder.zip`. It checks the Pages size limit for both files. The ZIP uses the Git commit being built and skips runtime directories, `.env` files other than the root `.env.example`, and common credential and private-key filenames. Build after committing a source change to include that change in the ZIP. The regular `npm run build` remains the build for the local Scala server.

## Refresh the public catalogue

1. Run the ordinary [local project](operations.md) with its live Scala catalogue. Let the collector finish and then confirm Spark has stored its updates. The local API must be healthy and serving the intended catalogue.
2. Export the public fields from the repository root.

   ```powershell
   npm --prefix frontend run catalogue:export
   ```

   Pass a different loopback API origin after `--` when running locally on another port. For the default Docker Compose setup, that's `npm --prefix frontend run catalogue:export -- http://127.0.0.1:8080`.
3. Review `data/pages-catalogue.json` before committing it. Check the listing count, source coverage, and changes to official links and deadlines. The exporter reads only the healthy local live Scala API, compares two full paginated reads, and replaces the candidate only after both agree. It retains source links, dated evidence, and factual listing fields. Long source excerpts, profile data, and internal event metadata are excluded.
4. Open a GitHub pull request with the refreshed file. After it is reviewed and merged, the Cloudflare account owner runs `npm --prefix frontend run build:pages` from that commit and uploads `frontend/dist` from their private Cloudflare session. Check the updated date, a listing detail, and the download on the deployed site. To undo a bad refresh, roll back from the Pages deployments screen and revert the catalogue commit on GitHub.

Until the first reviewed refresh, the Pages build verifies `data/sample.jsonl` against its historical manifest and uses that snapshot. Refreshes use `data/pages-catalogue.json` and its recorded SHA-256. The historical inputs remain available for replay and reproducible benchmark runs.
