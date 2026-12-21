# TV4 dialog rotation validation

Base: `d9262ed9bcd2bf80087e09ad585dcd8105780781`.
Branch: `fix/tv4-dialog-rotation`.

## Root causes

- The due-date picker was a local `DatePickerDialog` variable. Neither its open state nor its unconfirmed selected date was saved, so Activity destruction removed it.
- `confirm(String, Runnable)` retained an Activity callback without a restorable action descriptor. Rotation removed the dialog and its target/action context.

## Fix

`CollaborationViewModel` stores only JSON descriptors in `SavedStateHandle`: picker draft ID, Space ID and pending date; confirmation action (`CLOSE_POLL`, `LEAVE_GROUP`, `REMOVE_MEMBER`), Space/target IDs and member display name. Server lists, credentials and UI objects are not stored there.

The Activity restores the Task form first and then one picker; the picker updates pending state while the confirmed `dueDate` changes only on OK. Cancel/Back keep the confirmed draft intact. The minimum selectable day and final validation remain based on Asia/Ho_Chi_Minh. An overnight restore clamps a now-past pending day to today without committing it to the draft.

Confirmation descriptors are consumed before scheduling the existing ViewModel/Repository mutation. Repeated button callbacks cannot replay a consumed action. Current group/object flags are checked again, with the backend remaining authoritative. Navigation, revoked Space access, logout and a new session clear pending state. UI session scope uses the existing TV1 account/session identity, so refresh in the same session preserves drafts while a fresh login cannot restore another session's action.

Cancellation is attached to explicit negative buttons and user Cancel/Back events; dismiss callbacks only release the matching local Dialog reference. Old dialogs have listeners detached and are dismissed on Activity destruction, so a late dismiss cannot cancel a restored draft. No Activity, View, Dialog or Runnable is placed in saved state. No configChanges workaround, new dependency, backend, schema or API change.

## Changed files

- `app/src/main/java/vn/edu/course/helloworld/CollaborationActivity.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationViewModel.java`
- `app/src/test/java/vn/edu/course/helloworld/CollaborationViewModelTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationDialogFixture.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationDialogRotationTest.java`
- This report.

## Validation

- Unit: 100 tests, zero failures/errors. Includes five new SavedState restoration, picker validation/cancel, session/navigation/permission and confirmation exactly-once tests.
- Debug build/test APK: PASS.
- Lint: PASS, zero errors, 254 warnings (no suppressions added).
- Physical OPPO CPH1937, Android 11 / API 30: **9/9 PASS**, zero ignored (8 new lifecycle/regression cases + the existing CollaborationLayoutTest). The 8 cases cover unconfirmed date across three recreations, Cancel/Back, confirmed date and one Task save, each confirmation action, exact write counts/double-clicks, group navigation/new-login isolation, Poll draft/create/vote/change-vote and Smart Action draft/save/edit.

The instrumentation fixture runs exclusively in `.tv4review` with a loopback REST double, rejects a production package/URL, and does not access the user's database/session. Existing tests were not removed, skipped or disabled. Initial new-test failures exposed ambiguous window/button selection, the test context's language and timing-sensitive form cancellation. Cancellation was also hardened against late dismissal callbacks. Final tests target the exact dialog root, use Activity resources, wait for the restored form/IME geometry before touching Save, and retain the exact API-count assertions.

Reproduce:

```powershell
.\gradlew.bat --init-script scripts\adaptive-review.init.gradle -PzoloApiUrl=http://127.0.0.1:38888/api/v1 :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb shell am instrument -w -e class vn.edu.course.helloworld.CollaborationDialogRotationTest,vn.edu.course.helloworld.CollaborationLayoutTest vn.edu.course.helloworld.tv4review.test/androidx.test.runner.AndroidJUnitRunner
```

## Manual OPPO checks still recommended

1. Build the ordinary debug APK with the real local API address (omit the fixture init script/property), install as an update, then open Collaboration with an authorized account.
2. Create/edit Task; fill title, description and assignee, confirm an initial future date. Reopen the calendar, select a different future date without OK, physically rotate portrait/landscape repeatedly. Check the selected day and all fields survive. Cancel/Back must retain the initial date; OK must update it. Save must create/edit once.
3. Open Close Poll, rotate, Cancel/Back: Poll remains open. Repeat and Confirm: correct Poll closes once.
4. Repeat with Remove Member and Leave Group where legacy-management controls are available. UniSpace-managed groups keep TV3's management restrictions; do not enable old controls for this test.
5. Navigate back to groups or change the account/login session while an action is pending. No old dialog/action may reappear. Also verify permission revocation and a date picker left open overnight.

## Limits

ActivityScenario.recreate is tested on a physical OPPO; manual sensor rotation and real backend E2E operations remain distinct checks. Process restoration is covered by SavedStateHandle snapshots in unit tests; OS-killed process recovery and heap leak profiling were not executed. Real MySQL/API integration tests requiring the disposable backend are not counted as PASS. The fixture checks paths, payloads and write counts, not backend authorization implementation.

`run-backend.bat` was already untracked and is excluded from this change.
