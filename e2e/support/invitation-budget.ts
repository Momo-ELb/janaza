// The backend accepts 30 attempts a minute in total on POST /api/v1/me/invitation, whatever they hold, and 5 per account
// in 15 minutes (M2-15 spec, section 2.1). InvitationRateLimiter keeps its buckets in memory, on the backend's injected
// clock (the real time outside the time project): the global one holds 30 tokens and gets one back every 2 seconds.
//
// A run of the api project sends about 20 attempts (contract.spec.ts, me.spec.ts, admin-publishers.spec.ts): within a
// run, that leaves room for every one of them, as long as the tests that only need a publisher, not the invitation
// itself, link it in SQL (support/publishers.ts, seedPublisher). The 429 of the global limit is checked last
// (tests/last/invitation-limit.spec.ts): it spends what is left of the minute.
// A run that starts less than a minute after the previous one ended would find the bucket partly spent, and its
// invitation tests would get 429: global setup waits for the rest of that minute (support/run-lock.ts, which records when
// each run ends). In CI each job starts a new backend: nothing waits.

/** The route that links an account to a publisher by its invitation code. */
export const INVITATION = '/api/v1/me/invitation';

/** The global bucket of the invitation route refills completely in a minute. */
export const INVITATION_LIMIT_REFILL_MS = 60_000;
