# Reviewing duplicate scholarship listings

Open **نظرة على الفرص** in the local app and choose **بدء مراجعة التكرار**. The review covers the latest completed Spark batch, regardless of the search filters. The public site and the ordinary Insights response do not expose decisions or notes.

## First six cases

The [26 December review](../benchmarks/snapshots/cross-source-review-2026-12-26.tsv) left six of the 19 flagged pairs uncertain. The table summarizes [the saved records](https://github.com/Ash-our/Scholar-finder/blob/9df16841eedd403e39be4c592c3a770f6b48ba94/data/pages-catalogue.json), which may differ from a later call. Use the official links in the comparison to check the current evidence before deciding.

| Pair | Evidence in the two listings | What would settle it |
| --- | --- | --- |
| Imperial President’s PhD | 11 January and 1 March 2027. One source explicitly says January round. | Keep separate if applications close in distinct rounds. |
| Galway PhD | 8 January and 2 February 2027. Only one title specifies Government of Ireland funding. | Check the named funder and whether a nomination deadline differs from the final application deadline. |
| University of the People Gaza | Same bachelor’s award page. One cycle is missing, one source says rolling and neither provides a closing date. | Verify that the rolling entry covers the same intake. |
| EMLE | Both close on 31 December 2026. Only one title specifies the Outreach fee waiver. | Check whether the second listing offers that waiver or describes general admission. |
| Edinburgh Doctoral College | A 19 January school deadline falls inside a wider university date range. | Compare the school and subject coverage. A general listing can cover several distinct calls. |
| KAIST Graduate | Both deadline texts point to 5 February 2027. Only one explicitly says Fall 2027. | Check the missing intake against the graduate admission calendar. |

## Record a decision

1. **الأولوية** shows unresolved priority cases, with conflicting dates first. **كلّ ما ينتظر القرار** includes these cases and the other pending pairs. Choose a pair from the dropdown.
2. Compare both sources, providers, degree levels, cycles and deadline wording. Use **عرض التفاصيل** for the live listing and **الرابط الرسمي** for the provider’s page.
3. Choose **تأكيد التكرار** only for the same award and application round. Choose **إبقاء الإعلانين منفصلين** for distinct calls, or **تأجيل القرار** if evidence is missing. Enter a reason of 1–500 characters and select **حفظ القرار**.
4. To revise an approval or separation, open its status tab, inspect **سجل القرارات**, and choose **إعادة فتح المراجعة** with a reason. Deferred cases can also be decided directly.

An approval records a link between two source IDs. All listings, verification evidence, publication data and counts stay intact. No decision is inferred from the benchmark labels.

## Storage and concurrency

The local UI uses `POST /api/local/duplicate-reviews` with a same-origin loopback request and `X-ScholarFinder-Action: review`. It sends `{"action":"list"}` to load the queue, or the review ID, current version, status and note to save a decision. Each save returns the updated queue. Access is local to the machine. There are no named reviewer accounts.

MongoDB stores the status and timestamped history in `duplicate_reviews`. Each entry references its Spark run. Matching uses both listings’ IDs, sources, titles, providers, links, cycles, degrees and deadline evidence. A later run with unchanged evidence retains the decision. Changed evidence creates a new pending case if Spark still flags the pair. Prior decisions remain stored separately.

A stale version, a missing candidate or changed live evidence returns HTTP 409. Use **تحديث القائمة** to review the latest state. If the collector has already changed a listing, wait for the next Spark batch before retrying. The queue only shows pairs present in the latest completed batch.
