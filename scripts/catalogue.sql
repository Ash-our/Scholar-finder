CREATE TABLE IF NOT EXISTS publishers (
  device TEXT PRIMARY KEY CHECK (length(device) = 64)
);

CREATE TABLE IF NOT EXISTS catalogue (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  revision INTEGER NOT NULL,
  body TEXT NOT NULL
);

INSERT OR IGNORE INTO catalogue (id, revision, body) VALUES (1, 0, '{"items":[]}');
