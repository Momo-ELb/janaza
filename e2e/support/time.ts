// Dates are computed from today, never hard-coded, so the tests do not expire. Date rules use Europe/Brussels
// (CLAUDE.md). Tests that depend on time drive the backend's clock; they never sleep for real time.

const DAY_MS = 86_400_000;
const MINUTE_MS = 60_000;

/** The date of an instant in Brussels ("yyyy-mm-dd"). */
export function dateInBrussels(instant: Date): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Brussels' }).format(instant);
}

/** Today in Brussels ("yyyy-mm-dd"), at the real time. The tests of the driven clock use dateInBrussels(drivenNow()). */
export function todayInBrussels(): string {
  return dateInBrussels(new Date());
}

/** The ISO date `days` after `date` (both "yyyy-mm-dd"). */
export function addDays(date: string, days: number): string {
  const result = new Date(`${date}T00:00:00Z`);
  result.setUTCDate(result.getUTCDate() + days);
  return result.toISOString().slice(0, 10);
}

/**
 * The ISO date `months` after `date`, as java.time's LocalDate.plusMonths: the same day of the month, or the last day of
 * a shorter month (the backend's 12 months of the private log, M2-20 spec, section 2).
 */
export function addMonths(date: string, months: number): string {
  const [year, month, day] = date.split('-').map(Number) as [number, number, number];
  const target = new Date(Date.UTC(year, month - 1 + months, 1));
  const lastDay = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
  target.setUTCDate(Math.min(day, lastDay));
  return target.toISOString().slice(0, 10);
}

/** An instant `days` from now (negative: in the past), on a whole minute like a published prayer time. */
export function daysFromNow(days: number): Date {
  return new Date(Math.ceil(Date.now() / MINUTE_MS) * MINUTE_MS + days * DAY_MS);
}

/** An instant `minutes` from now, on a whole minute like a published prayer time. */
export function minutesFromNow(minutes: number): Date {
  return new Date(Math.ceil(Date.now() / MINUTE_MS) * MINUTE_MS + minutes * MINUTE_MS);
}

/** The wall-clock time of an instant in Brussels, "HH:MM" on 24 hours. */
export function brusselsTime(instant: Date): string {
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/Brussels',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(instant);
}

/** ISO-8601 date ("yyyy-mm-dd"), as the API returns days. */
export const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** ISO-8601 instant in UTC, as the API returns them. */
export const ISO_UTC_INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$/;

/** The instant as the API writes it: ISO-8601 in UTC, without milliseconds when there are none. */
export function isoInstant(instant: Date): string {
  return instant.toISOString().replace('.000Z', 'Z');
}

/** The instant written with a fixed UTC offset such as "+02:00" (ISO-8601, without milliseconds). */
export function withOffset(instant: Date, offset: string): string {
  const match = /^([+-])(\d{2}):(\d{2})$/.exec(offset);
  if (!match) throw new Error(`Not an offset: ${offset}`);
  const [, sign, hours, minutes] = match;
  const offsetMs = (sign === '-' ? -1 : 1) * (Number(hours) * 60 + Number(minutes)) * MINUTE_MS;
  return new Date(instant.getTime() + offsetMs).toISOString().slice(0, 19) + offset;
}

/** True within `minutes` of midnight in Brussels, when a date computed by the test may differ from the backend's. */
export function nearBrusselsMidnight(minutes = 1): boolean {
  const [hours, mins] = brusselsTime(new Date()).split(':').map(Number) as [number, number];
  const sinceMidnight = hours * 60 + mins;
  return sinceMidnight < minutes || sinceMidnight >= 24 * 60 - minutes;
}

/**
 * An ISO-8601 instant in UTC as PostgreSQL stores it: microseconds since the epoch, the nanoseconds of the backend's
 * clock rounded half up (timestamptz). The API writes an instant it has just computed with nanoseconds, and the same
 * instant read back from the database with microseconds (defect reported with M2-15 e2e): compare them with this.
 */
export function storedMicros(instant: string): bigint {
  const match = /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?Z$/.exec(instant);
  if (!match) throw new Error(`Not an ISO-8601 instant in UTC: ${instant}`);
  const [, seconds = '', fraction = ''] = match;
  const nanos = BigInt(fraction.padEnd(9, '0'));
  return (BigInt(Date.parse(`${seconds}Z`)) / 1000n) * 1_000_000n + (nanos + 500n) / 1000n;
}

/** An hour in microseconds, to compare with storedMicros. */
export const HOUR_MICROS = 3_600_000_000n;
