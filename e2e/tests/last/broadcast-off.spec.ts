import { messagesFromTheBackend } from '../../support/fcm';
import { expect, test } from '../../support/fixtures';

// Nothing is broadcast before M2-32, and M2-32 keeps the broadcast off until the acceptance of the announcements (M2-23)
// is green (CLAUDE.md, ADR 0004, point 1). This test runs in the last project, once every other test of the run is
// done: by then the api project has published announcements, anonymous and named (announcements-publish.spec.ts,
// announcements-acceptance.spec.ts, admin-publishers.spec.ts, contract.spec.ts...), and the time project has corrected,
// postponed, masked, withdrawn and expired others (tests/time/). The fake FCM keeps what it received until its container
// restarts.

test.describe('Broadcast off during the whole run (ADR 0004, point 1; C3; M2-23, section 3)', () => {
  test('C3-off the fake FCM received no message from the backend after every publication of the run', async ({
    request,
  }) => {
    expect(await messagesFromTheBackend(request)).toEqual([]);
  });
});
