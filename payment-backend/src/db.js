import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

function ensureColumn(db, tableName, columnName, definition) {
  const columns = db.prepare(`PRAGMA table_info(${tableName})`).all();
  if (!columns.some((c) => c.name === columnName)) {
    db.exec(`ALTER TABLE ${tableName} ADD COLUMN ${columnName} ${definition}`);
  }
}

export function openDatabase(dbPath) {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }

  const db = new DatabaseSync(dbPath);
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = ON;

    CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      email TEXT NOT NULL UNIQUE COLLATE NOCASE,
      display_name TEXT NOT NULL,
      password_hash TEXT NOT NULL,
      role TEXT NOT NULL DEFAULT 'customer' CHECK(role IN ('customer', 'admin')),
      is_active INTEGER NOT NULL DEFAULT 1,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS sessions (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      device_label TEXT,
      access_token_hash TEXT NOT NULL UNIQUE,
      refresh_token_hash TEXT NOT NULL UNIQUE,
      access_expires_at TEXT NOT NULL,
      refresh_expires_at TEXT NOT NULL,
      revoked_at TEXT,
      created_at TEXT NOT NULL,
      FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
    );

    CREATE TABLE IF NOT EXISTS orders (
      id TEXT PRIMARY KEY,
      user_id TEXT,
      item_id TEXT NOT NULL,
      item_name TEXT NOT NULL,
      amount_paise INTEGER NOT NULL CHECK(amount_paise >= 100),
      currency TEXT NOT NULL DEFAULT 'INR',
      status TEXT NOT NULL,
      payment_mode TEXT NOT NULL DEFAULT 'payment_link',
      gateway_link_id TEXT UNIQUE,
      gateway_qr_id TEXT,
      gateway_order_id TEXT,
      gateway_payment_id TEXT,
      payment_url TEXT,
      qr_image_url TEXT,
      qr_content TEXT,
      refunded_paise INTEGER NOT NULL DEFAULT 0,
      mismatch_note TEXT,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL,
      FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL
    );

    CREATE TABLE IF NOT EXISTS webhook_events (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      event_id TEXT NOT NULL UNIQUE,
      event_type TEXT NOT NULL,
      signature_valid INTEGER NOT NULL,
      outcome TEXT NOT NULL,
      order_id TEXT,
      payload_json TEXT NOT NULL,
      received_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS refunds (
      id TEXT PRIMARY KEY,
      order_id TEXT NOT NULL,
      gateway_refund_id TEXT UNIQUE,
      amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
      status TEXT NOT NULL,
      reason TEXT,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL,
      FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE
    );

    CREATE TABLE IF NOT EXISTS reconciliation_runs (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      checked_count INTEGER NOT NULL,
      fixed_count INTEGER NOT NULL,
      mismatch_count INTEGER NOT NULL,
      details_json TEXT NOT NULL,
      ran_at TEXT NOT NULL
    );
  `);

  // Safe migrations for existing databases created before UPI QR / Auth support.
  ensureColumn(db, 'orders', 'payment_mode', "TEXT NOT NULL DEFAULT 'payment_link'");
  ensureColumn(db, 'orders', 'gateway_qr_id', 'TEXT');
  ensureColumn(db, 'orders', 'qr_image_url', 'TEXT');
  ensureColumn(db, 'orders', 'qr_content', 'TEXT');
  ensureColumn(db, 'orders', 'user_id', 'TEXT');

  db.exec(`
    CREATE UNIQUE INDEX IF NOT EXISTS idx_orders_gateway_qr_id ON orders(gateway_qr_id) WHERE gateway_qr_id IS NOT NULL;
    CREATE INDEX IF NOT EXISTS idx_orders_user_id ON orders(user_id);
    CREATE INDEX IF NOT EXISTS idx_sessions_user_id ON sessions(user_id);
  `);

  return db;
}

export function nowIso() {
  return new Date().toISOString();
}

export function mapUserRow(row) {
  if (!row) return null;
  return {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    role: row.role,
    createdAt: row.created_at,
  };
}

export function mapOrderRow(row, refunds = []) {
  if (!row) return null;
  return {
    id: row.id,
    userId: row.user_id ?? null,
    itemId: row.item_id,
    itemName: row.item_name,
    amountPaise: row.amount_paise,
    amountRupees: Number((row.amount_paise / 100).toFixed(2)),
    currency: row.currency,
    status: row.status,
    paymentMode: row.payment_mode || 'payment_link',
    gatewayLinkId: row.gateway_link_id,
    gatewayQrId: row.gateway_qr_id ?? null,
    gatewayOrderId: row.gateway_order_id,
    gatewayPaymentId: row.gateway_payment_id,
    paymentUrl: row.payment_url,
    qrImageUrl: row.qr_image_url ?? null,
    qrContent: row.qr_content ?? null,
    refundedPaise: row.refunded_paise,
    refundedRupees: Number((row.refunded_paise / 100).toFixed(2)),
    refundablePaise: Math.max(0, row.amount_paise - row.refunded_paise),
    mismatchNote: row.mismatch_note,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    refunds: refunds.map((r) => ({
      id: r.id,
      orderId: r.order_id,
      gatewayRefundId: r.gateway_refund_id,
      amountPaise: r.amount_paise,
      amountRupees: Number((r.amount_paise / 100).toFixed(2)),
      status: r.status,
      reason: r.reason,
      createdAt: r.created_at,
      updatedAt: r.updated_at,
    })),
  };
}
