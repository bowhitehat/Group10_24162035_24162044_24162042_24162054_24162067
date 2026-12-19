# TV1 state and local demo testing

- Home: ViewModel + SavedStateHandle retains section, query and label filter. Notification dialog uses DialogFragment and its arguments to restore the visible snapshot.
- OTP: an in-memory ViewModel retains the resend deadline and current demo code across recreation. No password or OTP is added to SavedStateHandle.
- Friend search: ViewModel retains result, source and tab. Status draft uses SavedStateHandle to avoid overwriting edits with another profile fetch after rotation.
- Security dialogs, theme/language/cache choices, privacy audience choices, friend request and profile safety dialogs retain their draft using Tv1DialogState. Dialog state contains no Activity/View references; sensitive drafts remain in memory and are cleared on dismissal.
- TV1 feedback uses an in-app Snackbar rather than system Toast. Night primary icons use a brighter lavender; text/icon palette contrast is checked on device.

## Local OTP

Set `DEMO_OTP_USER_IDS` in the untracked `backend/.env` to the explicit numeric IDs of local test users. Restart backend after editing it. This applies only to login OTP and is ignored in production. Other accounts use the configured provider; SMTP codes are not returned as demo codes. Demo users must have two-factor login enabled.

## Recycler fixtures

From `backend`, run `node scripts/seed-recycler-demo.js`. Creates/reuses 100 clearly named accounts under `example.invalid` and 100 direct conversations with Minh Nguyễn. Does not send messages or emails, overwrite existing users, or run in production. Local data is not included in Git.

## Validation

- Android debug and instrumentation APK builds passed.
- Samsung SM-J610F: Tv1RotationTest passed 5 tests (notification restoration, password draft, Home query/filter, OTP cooldown, night contrast).
- Samsung SM-J610F: opt-in RecyclerDemoDeviceTest passed: login via demo OTP, API returns >=100 conversations, RecyclerView binds and scrolls to the final row.
- Backend: demo OTP and TV1 security suites passed 23 tests; 18 optional MySQL-suite tests were skipped because the dedicated test URL was not configured. Actual local MySQL was used for demo seeding and phone login/list checks.
- Device build for this test uses `http://127.0.0.1:3000/api/v1` and `adb reverse tcp:3000 tcp:3000`. USB must remain connected. This build override does not change the repository's default API configuration.

Recreation tests do not establish that every asynchronous operation or every screen in the app is rotation-safe. Real email delivery was not sent during this test; routing was verified using a capturing provider.
