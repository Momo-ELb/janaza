// The backend accepts 60 requests a minute on /api/v1/reports in each of its global buckets, whatever they hold: a valid
// report, an invalid one, a body too large (413) or not JSON (415), another method (405) (M2-14 spec, section 4, and
// amendment of 2026-10-29, point 5; M2-18-M2-19 spec, section 10.3). The bucket of the reports on a live announcement,
// the bucket of the masking reports and the bucket of everything else are separate. Each is a token bucket of 60 that
// refills one token a second, in memory, on the backend's injected clock: the real time, except in the time project,
// which drives it forward (that refills the buckets) and sets it back to the real time after each file (a bucket then
// counts from that time on, M2-23 review).
//
// The api project sends about 45 requests to the "other" bucket (reports.spec.ts, problems.spec.ts, contract.spec.ts,
// moderation.spec.ts): within a run, that leaves room for every one of them. The 429 is checked last, once every other
// test is done (tests/last/report-limit.spec.ts, the teardown project of setup): it spends what is left of the minute.
// A run that starts less than a minute after the previous one ended would find the bucket spent, and its report tests
// would get 429: global setup waits for the rest of that minute (support/run-lock.ts, which records when each run ends).
// In CI each job starts a new backend: nothing waits.

/** The anonymous report route, whose every request takes a token of a global bucket. */
export const REPORTS = '/api/v1/reports';

/** A bucket of the report route refills completely in a minute. */
export const REPORT_LIMIT_REFILL_MS = 60_000;
