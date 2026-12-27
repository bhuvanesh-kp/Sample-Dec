CREATE KEYSPACE IF NOT EXISTS url_shortner
  WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};

CREATE TABLE IF NOT EXISTS url_shortner.url_mapping (
  short_url text PRIMARY KEY,
  url text,
  created_at timestamp,
  expires_at timestamp,
  owner_id uuid
);

CREATE TABLE IF NOT EXISTS url_shortner.url_clicks (
  short_url text PRIMARY KEY,
  click_count counter
);

CREATE TABLE IF NOT EXISTS url_shortner.owner (
  user_id uuid PRIMARY KEY,
  name text,
  email text,
  password_hash text
);