-- Phones that get the job agent's push notifications (Hacksgiving piece 4). The app registers its
-- Firebase Cloud Messaging token after sign-in and whenever Firebase gives it a new one. A token
-- that Firebase reports as gone (the app was uninstalled) is deleted when a send fails on it.

CREATE TABLE devices (
  token TEXT PRIMARY KEY,                  -- the FCM registration token
  owner TEXT NOT NULL,                     -- the signed-in Google email
  platform TEXT NOT NULL DEFAULT 'android',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE INDEX devices_by_owner ON devices (owner);
