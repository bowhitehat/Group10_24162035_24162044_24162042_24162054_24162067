# Vietnamese demo accounts

100 fictional Vietnamese names for local app testing. These are not identities of actual people. Emails under `demo.zolo.test` are login identifiers, not real mailboxes. Passwords in this fixture are intentionally public demo credentials, never production credentials.

From `backend`, run `node scripts/seed-recycler-demo.js`. This migrates old Recycler Demo users in place, preserving user IDs, conversations and messages. Re-running does not reset passwords of already migrated accounts. It adds their IDs to the local `.env` demo OTP allowlist. Restart backend afterward. Production ignores this allowlist.

Demo login, password reset and phone-change OTP are returned to the app without email/SMS delivery. New-user registration still uses the configured delivery provider.

Account list: `../../docs/TAI_KHOAN_DEMO_100.csv`.

## Avatar attribution

Adventurer illustrations by Lisa Wischofsky, distributed through DiceBear, licensed under CC BY 4.0.

- Style and attribution: https://www.dicebear.com/styles/adventurer/
- Original: https://www.figma.com/community/file/1184595184137881796
- License: https://creativecommons.org/licenses/by/4.0/

Images generated using DiceBear 9.x with a distinct fixture seed per user, rendered as 128px PNGs. No other image edits. Cached originals are in `demo-avatars/`; the seed copies them into backend uploads using the existing profile-image access rules.
