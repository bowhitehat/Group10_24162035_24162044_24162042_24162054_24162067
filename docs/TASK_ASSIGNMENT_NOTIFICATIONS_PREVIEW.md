# Task assignment notifications – local preview

Base: be8c332. Review branch: codex/task-assignment-notifications. Background push still requires Firebase configuration.

## Behavior

- Creating a Task (including Smart Action) notifies its assignee after commit.
- Reassigning to another member notifies the new assignee. Unassigning, self-assignment, ordinary title edits and duplicate create request IDs do not notify.
- Notifications are stored in the existing inbox and sent through the existing data-only FCM webhook.
- Inbox entries and system notifications open the exact Space/Task. Notification identities include recipient, Space and Task to prevent one destination overwriting another. Collaboration validates the current recipient and loads through its existing authorized REST API.
- Tablet selects the target Task pane; phone scrolls to its card.

## Configuration required for background push

The checkout currently has no `app/google-services.json`. Obtain the Android Firebase configuration for the existing app project and rebuild; do not commit private service account credentials. Configure the existing backend `FCM_WEBHOOK_URL` (and `FCM_WEBHOOK_TOKEN` where needed) with a sender that forwards data-only high-priority messages. Register device push tokens by signing in/opening the app and allow Android notification permission. No second Socket.IO server/session is used.

`TASK_ASSIGNED` is added to fresh schema and through an additive idempotent migration invoked before the first stored Task notification. Existing types are retained. The MySQL user needs ALTER permission for this first migration.

## Validation

- Backend: 208 PASS, 189 SKIP (MySQL integration configuration unavailable). Five new tests cover assignment/reassignment, duplicate/self/unassigned cases, commit/rollback behavior, delivery errors and additive migration behavior.
- Android: debug/test APK build, 95 unit tests and lint PASS.
- Physical Android: TaskNotificationIntentTest 3/3 PASS (exact destination, distinct Task/account identities, malformed payload rejection).
- Real two-account assignment/inbox flow, actual MySQL migration and actual background FCM delivery: NOT VERIFIED. Do not treat intent tests as end-to-end push tests.

## Manual test

1. A creates a Task assigned to B. B opens Home notification inbox and taps it: correct Task opens.
2. A edits title without changing assignee: no additional assignment notification.
3. A reassigns B to C: C gets a new assignment notification.
4. With Firebase configured, put B in background and repeat assignment; tap system notification.
5. Switch accounts before tapping an old notification: it must not open the old recipient's Task. Remove B's access: authorized REST must deny access.

## Limits

Notification persistence/delivery is best effort after Task commit, following the existing notification service pattern. A database notification-write failure or process crash after Task commit is not retried by a durable outbox. FCM transport failure leaves the stored inbox item but no push retry is implemented by this preview. Reassignment does not revoke notifications already delivered to the prior assignee; current server authorization governs access on opening.
