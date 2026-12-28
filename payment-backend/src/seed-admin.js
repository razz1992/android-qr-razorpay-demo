import readline from 'node:readline/promises';
import { stdin as input, stdout as output } from 'node:process';
import { hashPassword, isValidEmail, makeUserId, normalizeEmail, validatePassword } from './auth.js';
import { loadConfig } from './config.js';
import { nowIso, openDatabase } from './db.js';

async function main() {
  const config = loadConfig();
  const db = openDatabase(config.dbPath);

  let email = normalizeEmail(process.env.ADMIN_EMAIL || '');
  let displayName = (process.env.ADMIN_NAME || '').trim();
  let password = process.env.ADMIN_PASSWORD || '';

  const rl = !email || !password ? readline.createInterface({ input, output }) : null;
  try {
    if (!email && rl) email = normalizeEmail(await rl.question('Admin email: '));
    if (!displayName && rl) displayName = (await rl.question('Display name [Admin]: ')).trim();
    if (!password && rl) password = await rl.question('Admin password (min 8 chars): ');
  } finally {
    rl?.close();
  }

  if (!displayName) displayName = 'Admin';
  if (!isValidEmail(email)) {
    console.error('Error: Invalid email address.');
    process.exit(1);
  }
  const passwordError = validatePassword(password);
  if (passwordError) {
    console.error(`Error: ${passwordError}`);
    process.exit(1);
  }

  const passwordHash = await hashPassword(password);
  const existing = db.prepare('SELECT id FROM users WHERE email = ?').get(email);
  const ts = nowIso();

  if (existing) {
    db.prepare(
      `UPDATE users
       SET display_name = ?, password_hash = ?, role = 'admin', is_active = 1, updated_at = ?
       WHERE id = ?`,
    ).run(displayName, passwordHash, ts, existing.id);
    console.log(`Updated existing user '${email}' to ADMIN (${existing.id}).`);
  } else {
    const id = makeUserId();
    db.prepare(
      `INSERT INTO users (id, email, display_name, password_hash, role, is_active, created_at, updated_at)
       VALUES (?, ?, ?, ?, 'admin', 1, ?, ?)`,
    ).run(id, email, displayName, passwordHash, ts, ts);
    console.log(`Created ADMIN user '${email}' (${id}).`);
  }

  db.close();
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
