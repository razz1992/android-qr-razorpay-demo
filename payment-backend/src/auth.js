import crypto from 'node:crypto';
import { nowIso } from './db.js';

const SCRYPT_KEY_LENGTH = 64;
const ACCESS_TTL_MS = 15 * 60 * 1000; // 15 minutes
const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000; // 30 days
const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function scryptAsync(password, saltBuffer) {
  return new Promise((resolve, reject) => {
    crypto.scrypt(password, saltBuffer, SCRYPT_KEY_LENGTH, (err, derivedKey) => {
      if (err) reject(err);
      else resolve(derivedKey);
    });
  });
}

export async function hashPassword(password) {
  const salt = crypto.randomBytes(16);
  const derived = await scryptAsync(password, salt);
  return `scrypt$${salt.toString('hex')}$${derived.toString('hex')}`;
}

export async function verifyPassword(password, storedHash) {
  if (typeof password !== 'string' || typeof storedHash !== 'string') return false;
  const parts = storedHash.split('$');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;

  const [, saltHex, hashHex] = parts;
  if (!saltHex || !hashHex) return false;

  const salt = Buffer.from(saltHex, 'hex');
  const expected = Buffer.from(hashHex, 'hex');
  if (salt.length < 8 || expected.length !== SCRYPT_KEY_LENGTH) return false;

  const actual = await scryptAsync(password, salt);
  return expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
}

export function hashToken(rawToken) {
  return crypto.createHash('sha256').update(rawToken).digest('hex');
}

export function normalizeEmail(raw) {
  return String(raw ?? '').trim().toLowerCase();
}

export function isValidEmail(email) {
  return email.length <= 254 && EMAIL_REGEX.test(email);
}

export function validatePassword(password) {
  if (typeof password !== 'string' || password.length < 8) {
    return 'Password must be at least 8 characters long.';
  }
  if (password.length > 128) {
    return 'Password must be at most 128 characters long.';
  }
  return null;
}

export function makeUserId() {
  return `usr_${crypto.randomBytes(6).toString('hex')}`;
}

function makeSessionId() {
  return `ses_${crypto.randomBytes(8).toString('hex')}`;
}

export function issueSession(db, { userId, deviceLabel = null, nowMs = Date.now(), accessTtlMs = ACCESS_TTL_MS, refreshTtlMs = REFRESH_TTL_MS }) {
  const sessionId = makeSessionId();
  const accessToken = crypto.randomBytes(32).toString('base64url');
  const refreshToken = crypto.randomBytes(32).toString('base64url');
  const accessExpiresAt = new Date(nowMs + accessTtlMs).toISOString();
  const refreshExpiresAt = new Date(nowMs + refreshTtlMs).toISOString();
  const createdAt = new Date(nowMs).toISOString();

  db.prepare(
    `INSERT INTO sessions (
      id, user_id, device_label, access_token_hash, refresh_token_hash,
      access_expires_at, refresh_expires_at, revoked_at, created_at
    ) VALUES (?, ?, ?, ?, ?, ?, ?, NULL, ?)`,
  ).run(
    sessionId,
    userId,
    deviceLabel ? String(deviceLabel).slice(0, 80) : null,
    hashToken(accessToken),
    hashToken(refreshToken),
    accessExpiresAt,
    refreshExpiresAt,
    createdAt,
  );

  return {
    sessionId,
    accessToken,
    refreshToken,
    accessExpiresAt,
    refreshExpiresAt,
  };
}

export function extractBearerToken(authHeader) {
  if (typeof authHeader !== 'string') return null;
  const parts = authHeader.trim().split(/\s+/);
  if (parts.length !== 2 || parts[0].toLowerCase() !== 'bearer') return null;
  return parts[1] || null;
}

export function authenticateRequest(db, authHeader, nowMs = Date.now()) {
  const rawToken = extractBearerToken(authHeader);
  if (!rawToken) return null;

  const row = db
    .prepare(
      `SELECT
         s.id AS session_id,
         s.access_expires_at,
         s.revoked_at,
         u.id,
         u.email,
         u.display_name,
         u.role,
         u.is_active,
         u.created_at
       FROM sessions s
       JOIN users u ON u.id = s.user_id
       WHERE s.access_token_hash = ?`,
    )
    .get(hashToken(rawToken));

  if (!row) return null;
  if (row.revoked_at || !row.is_active) return null;
  if (Date.parse(row.access_expires_at) <= nowMs) return null;

  return {
    sessionId: row.session_id,
    user: {
      id: row.id,
      email: row.email,
      displayName: row.display_name,
      role: row.role,
      createdAt: row.created_at,
    },
  };
}

export function rotateRefreshToken(
  db,
  rawRefreshToken,
  { deviceLabel = null, nowMs = Date.now(), accessTtlMs = ACCESS_TTL_MS, refreshTtlMs = REFRESH_TTL_MS } = {},
) {
  if (typeof rawRefreshToken !== 'string' || !rawRefreshToken.trim()) {
    return { ok: false, error: 'Missing refresh token.' };
  }

  const row = db
    .prepare(
      `SELECT s.*, u.email, u.display_name, u.role, u.is_active, u.created_at AS user_created_at
       FROM sessions s
       JOIN users u ON u.id = s.user_id
       WHERE s.refresh_token_hash = ?`,
    )
    .get(hashToken(rawRefreshToken.trim()));

  if (!row) {
    return { ok: false, error: 'Invalid refresh token.' };
  }

  // Reuse detection: if an already-revoked refresh token is presented, revoke all active sessions for that user.
  if (row.revoked_at) {
    db.prepare('UPDATE sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL').run(
      nowIso(),
      row.user_id,
    );
    return { ok: false, error: 'Refresh token has been revoked. Please sign in again.' };
  }

  if (!row.is_active || Date.parse(row.refresh_expires_at) <= nowMs) {
    db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(nowIso(), row.id);
    return { ok: false, error: 'Session expired. Please sign in again.' };
  }

  db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ?').run(nowIso(), row.id);
  const tokens = issueSession(db, {
    userId: row.user_id,
    deviceLabel: deviceLabel ?? row.device_label,
    nowMs,
    accessTtlMs,
    refreshTtlMs,
  });

  return {
    ok: true,
    tokens,
    user: {
      id: row.user_id,
      email: row.email,
      displayName: row.display_name,
      role: row.role,
      createdAt: row.user_created_at,
    },
  };
}

export function revokeSession(db, sessionId) {
  db.prepare('UPDATE sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL').run(
    nowIso(),
    sessionId,
  );
}

export function createRateLimiter({ maxAttempts = 10, windowMs = 15 * 60 * 1000 } = {}) {
  const buckets = new Map();

  return {
    check(key, nowMs = Date.now()) {
      const cutoff = nowMs - windowMs;
      const existing = (buckets.get(key) || []).filter((ts) => ts > cutoff);
      if (existing.length >= maxAttempts) {
        buckets.set(key, existing);
        return false;
      }
      existing.push(nowMs);
      buckets.set(key, existing);
      return true;
    },
  };
}
