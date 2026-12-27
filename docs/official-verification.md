# Official call verification

The catalogue is a discovery tool. Its default view includes open calls, future calls and explicitly unverified listings, excluding known closed calls. The separate verified-open filter remains available.

`data/verification-rules.json` contains reviewed call-specific evidence rules, not a generic claim that all source results are open. Each rule pins the source title, cycle and deadline, the official URL, and multiple expected phrases about the programme/current window. `scala/src/main/scala/scholarshipmap/collectors/Verification.scala` reads the official page directly through the same bounded robots-aware HTTPS client, checks the evidence, records the actual read time and a SHA-256 digest, and publishes changes through Kafka. Eligibility fields remain uncertain unless their source supports them.

The local collector rechecks configured calls from Finder and ScholarPal on its six-hour cycle. `.\scripts\Invoke-Scala.ps1 verify` rechecks matching stored calls without crawling either source again. The `official` adapter reads four programme pages. The [source register](data-sources.md) also lists eight individual award pages that run as separate collectors.

The [scheduled Git refresh](pages.md#scheduled-verification-of-the-git-fallback) checks existing records in `data/pages-catalogue.json` independently of the local collector. It can renew evidence without changing the listing's original fetch time. A full catalogue export adds newly collected listings. See the [26 December results](verification.md) for counts at a fixed point in time.

If a page is inaccessible, prior evidence keeps its original date and expires under the normal seven-day rule. If a successful read contradicts the reviewed proof or announces closure, fresh verification is removed. Rolling/automatic programmes have an explicit internal review horizon; it is not a fabricated application deadline. Changed cycles or source deadlines require renewed review before old field corrections can apply.

For admission-linked awards, a rule may require `supporting_pages` in addition to the main page. Each page must match its own evidence on the same check. An inaccessible calendar cannot renew the award, and a changed date or closure clears the proof. The verification note records the main page digest first, followed by supporting digests in rule order.

A checked opening does not establish that a particular student is eligible. Examples include additional residence, admission, gender, age, language, prior-degree and research constraints. The five-field profile cannot establish these conditions.

Some funding terms describe when a recipient can lose an award. For the Shanghai Maritime and Brunel calls, `award_conditions` lists the exact sentences excluded from the general closure check. The full page must still match the programme and intake evidence. A separate closure notice invalidates verification. If an institution changes the language, review the new terms before updating the rule.

For funding without a published cutoff, the Gaza, Swinburne and Sydney rules clear the source deadline, mark its confidence as unknown and require another review after 1 January 2027 UTC. Sydney also requires the specific Semester 2 opening and excludes only the exact ineligible-degree list from closure detection. The normal seven-day limit still applies to every official read.

Important distinctions:

- Maastricht requires the master's admission file before10 December2026, followed by the scholarship application by1 February2027. The earlier prerequisite is retained as the actionable date, and both are explained.
- ETH ESOP closes at11:59AM CET on30 November2026 according to the separately checked official admission-dates page; it is not midnight.
- CURE is for researchers who have completed a PhD, not funding to earn a PhD.
- PARC requires Palestinian PhD students or PhD-qualified researchers and a specified field-research plan.
- Queen Mary awards are capacity-limited; the rolling label does not guarantee that funding remains.
- Reading's programme is automatic consideration, not a separate scholarship application deadline.

The frozen50-record MinHash experiment remains a historical benchmark. Adding real catalogue data does not alter or inflate its original sample size or measured outcomes.

## Dated reviews and deadline instructions

The [27 December follow-up](undergraduate-review-2026-12-27.md) includes four dated reviews of rendered university pages. The exact listing, original deadline, intake, URL, unknown status and absence of newer verification must still match. Each timestamp is fixed. Only fresh official evidence can renew it. The review note stores one digest per page, in the order linked in the report. For a rendered page the digest covers the extracted text lines without line numbers, joined by a newline. It will differ from a digest of the HTML.

For a reviewed multi-line `deadline_text`, put a short qualifier on the first line and the application instructions below it. The list pairs the calendar date with that qualifier. The detail view shows the other routes and dates. Sorting and expiration use the stored deadline for the named route, so reassess it before moving to the next intake.

### Undergraduate renewals for the 2027 intake

The four dated reviews from 27 December now have [automatic rules](../data/verification-rules.json) in the [scheduled Git check](pages.md#scheduled-verification-of-the-git-fallback). The initial reviews keep their original timestamps and digests. Only a new read that matches all the required pages can replace them. The next scheduled attempts before 3 January 2027 are 28 December, 31 December and 1 January at 04:23 UTC.

| Listing | Evidence required to renew |
| --- | --- |
| Griffith Vice Chancellor | An offer, the Australian Year 12 exception on 2 January and the separate general trimester dates. The January round ends in Brisbane time. Moving to the April round needs a new review. |
| Bard Berlin PIESC | The scholarship terms, the Fall 2027 regular decision event and the joint application and aid deadline. Only the robots request may follow Berlin’s redirect to the exact Bard missing-page URL. |
| UCD Global Excellence | An open 2027/28 call, the offer requirement, all three regional deadlines and the separate 5 February programme step. The search date stays 1 February for North American undergraduates. |
| NUS ASEAN | The eligible countries and automatic consideration through admission, plus the current qualification calendar showing both IB and other international applications open. An earlier school-specific window can close independently. |

Inspect the four records in the workflow artifact when checking coverage. A successful job can include source failures. A denied robots request or a script-only NUS challenge leaves the old proof to age normally. A readable page that no longer supports the rule removes verification. Never refresh a timestamp from a previous review.

## Rate-limited verification

A source can return every listing while a separate official website limits requests. When that verification request returns HTTP 429, the client stops contacting that host for the rest of its run. A later collection can try again. The listing keeps its source facts and gains no new verification timestamp. The Sources view and saved catalogue show the count in `verification_deferred`. The local collector log identifies each affected URL. Failures reading the source itself still produce `partial` or `error`, as do other verification errors.
