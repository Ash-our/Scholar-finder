# Temporary public HTTPS preview

The user selected a free temporary link. This exposes the actual local Scala API and React/TypeScript website through Pinggy SSH forwarding; Kafka, Scala Spark jobs and MongoDB continue running on the local computer. The API uses JDK HttpServer on Java 21. Default setup and workers run without Python. [Official Pinggy HTTP tunnel documentation](https://pinggy.io/docs/http_tunnels/) describes the SSH 443 endpoint used here.

From PowerShell7 in the project:

```powershell
.\scripts\Start-Project.ps1
.\scripts\Start-SharePreview.ps1
```

Use the HTTPS URL printed by the second command. It is also saved in ignored `.runtime/public-preview.json`. The recorded free session reported a **60-minute expiry**; use the current provider output for the active session. After expiry, rerun the command to start a new session and URL. Visitors may see Pinggy's screening page on their first visit; click **Enter site** to open the app. Frontend API and GeoJSON requests retain the `X-Pinggy-No-Screen: 1` header. Scala CORS configuration admits that header for configured origins. Health probes must match the actual ScholarshipMap health marker; `/api/health` also returns `implementation: Scala`. Browser QA opens the app normally.

Keep the computer awake, internet connected, project services running and the background SSH process alive. Closing the browser is fine. This is a demonstration link, not independent permanent hosting or an uptime guarantee. The Scala collector starts with the project, then runs every 6 hours; the next collection time and connection heartbeat are visible in the website. Public viewers use the same stored catalogue as local viewers. The Scala migration began with 361 existing records on 29 November 2026; public previews continue using the preserved Mongo catalogue rather than a replacement sample.

```powershell
# Stop only the public link
.\scripts\Stop-PublicPreview.ps1
# Stop link and project services, retaining data/checkpoints
.\scripts\Stop-Project.ps1
```

Only HTTP port8000 is forwarded. Kafka and MongoDB remain on loopback. SSH uses a dedicated ignored project key, dedicated known-hosts file, no personal SSH configuration and no personal agent identities. Logs are `.runtime/logs/share-preview.out.log` and `.runtime/logs/share-preview.err.log`. Scripts validate owned processes before stopping a former provider. Do not share private keys or runtime folders.

Cloudflare Quick Tunnel was attempted with an official digest-verified cloudflared binary, but its provisioning endpoint timed out/returned503 and later429. localhost.run provided public health access but its free bandwidth throttling prevented reliable full-page loading; it also rotated the domain during testing. It remains an optional fallback via `Start-SharePreview.ps1 -Provider localhost.run`: rerun that command to read and verify the latest rotated address, since old addresses can return `502 no tunnel`.

Pinggy remains the configured default; previous browser checks and current migration verification are recorded in [verification.md](verification.md). The prepared JVM Docker Compose configuration remains unexecuted on this host because Docker is absent; a permanent cloud deployment would require a separate host and resource setup. The repository is [Ash-our/Scholar-finder](https://github.com/Ash-our/Scholar-finder).
