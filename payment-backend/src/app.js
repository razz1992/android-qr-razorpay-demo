import crypto from 'node:crypto';
import http from 'node:http';
import {
  authenticateRequest,
  createRateLimiter,
  hashPassword,
  isValidEmail,
  issueSession,
  makeUserId,
  normalizeEmail,
  revokeSession,
  rotateRefreshToken,
  validatePassword,
  verifyPassword,
} from './auth.js';
import { CATALOG, createRandomTestItem, findCatalogItem } from './catalog.js';
import { mapOrderRow, mapUserRow, nowIso } from './db.js';
import { verifyWebhookSignature } from './razorpayClient.js';

const MAX_BODY_BYTES = 1024 * 1024; // 1 MB

const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Razorpay-Signature, x-razorpay-event-id',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
};

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    ...CORS_HEADERS,
  });
  res.end(body);
}

function sendHtml(res, statusCode, html) {
  res.writeHead(statusCode, { 'Content-Type': 'text/html; charset=utf-8' });
  res.end(html);
}

function getClientIp(req) {
  const forwarded = req.headers['x-forwarded-for'];
  if (typeof forwarded === 'string' && forwarded.trim()) {
    return forwarded.split(',')[0].trim();
  }
  return req.socket?.remoteAddress || 'unknown';
}

async function readRawBody(req) {
  const chunks = [];
  let total = 0;
  for await (const chunk of req) {
    total += chunk.length;
    if (total > MAX_BODY_BYTES) {
      const err = new Error('Request body too large');
      err.statusCode = 413;
      throw err;
    }
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

function parseJsonBody(rawBody) {
  if (!rawBody.length) return {};
  try {
    return JSON.parse(rawBody.toString('utf8'));
  } catch {
    const err = new Error('Invalid JSON body');
    err.statusCode = 400;
    throw err;
  }
}

function makeOrderId() {
  return `ord_${crypto.randomBytes(6).toString('hex')}`;
}

function makeRefundId() {
  return `ref_${crypto.randomBytes(6).toString('hex')}`;
}

function deriveOrderStatusFromRefunds(db, orderId) {
  const order = db.prepare('SELECT amount_paise FROM orders WHERE id = ?').get(orderId);
  if (!order) return null;

  const processed = db
    .prepare(
      `SELECT COALESCE(SUM(amount_paise), 0) AS total
       FROM refunds
       WHERE order_id = ? AND status = 'processed'`,
    )
    .get(orderId).total;

  const pending = db
    .prepare(
      `SELECT COUNT(*) AS count
       FROM refunds
       WHERE order_id = ? AND status = 'pending'`,
    )
    .get(orderId).count;

  let nextStatus = 'PAID';
  if (processed >= order.amount_paise) {
    nextStatus = 'REFUNDED';
  } else if (processed > 0) {
    nextStatus = 'PARTIALLY_REFUNDED';
  } else if (pending > 0) {
    nextStatus = 'REFUND_INITIATED';
  }

  db.prepare(
    'UPDATE orders SET refunded_paise = ?, status = ?, updated_at = ? WHERE id = ?',
  ).run(processed, nextStatus, nowIso(), orderId);

  return { refundedPaise: processed, status: nextStatus };
}

function findOrderForWebhook(db, payload) {
  const qrEntity = payload?.payload?.qr_code?.entity;
  const plEntity = payload?.payload?.payment_link?.entity;
  const payEntity = payload?.payload?.payment?.entity;
  const refEntity = payload?.payload?.refund?.entity;

  const localRef =
    qrEntity?.notes?.local_order_id ||
    plEntity?.reference_id ||
    plEntity?.notes?.local_order_id ||
    payEntity?.notes?.local_order_id ||
    refEntity?.notes?.local_order_id;

  if (localRef) {
    const byId = db.prepare('SELECT * FROM orders WHERE id = ?').get(localRef);
    if (byId) return byId;
  }

  if (qrEntity?.id) {
    const byQr = db.prepare('SELECT * FROM orders WHERE gateway_qr_id = ?').get(qrEntity.id);
    if (byQr) return byQr;
  }

  if (plEntity?.id) {
    const byLink = db.prepare('SELECT * FROM orders WHERE gateway_link_id = ?').get(plEntity.id);
    if (byLink) return byLink;
  }

  const paymentId = refEntity?.payment_id || payEntity?.id;
  if (paymentId) {
    const byPayment = db.prepare('SELECT * FROM orders WHERE gateway_payment_id = ?').get(paymentId);
    if (byPayment) return byPayment;
  }

  if (payEntity?.order_id) {
    const byGatewayOrder = db
      .prepare('SELECT * FROM orders WHERE gateway_order_id = ?')
      .get(payEntity.order_id);
    if (byGatewayOrder) return byGatewayOrder;
  }

  return null;
}

function getOrderWithRefunds(db, orderId) {
  const row = db.prepare('SELECT * FROM orders WHERE id = ?').get(orderId);
  if (!row) return null;
  const refunds = db
    .prepare('SELECT * FROM refunds WHERE order_id = ? ORDER BY created_at DESC')
    .all(orderId);
  return mapOrderRow(row, refunds);
}

const TEST_CONSOLE_HTML = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Payment Pipeline Admin Console</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 900px; margin: 24px auto; padding: 0 16px; line-height: 1.45; }
    h1 { margin-bottom: 4px; }
    .muted { color: #555; font-size: 13px; }
    .row { display: flex; flex-wrap: wrap; gap: 8px; margin: 12px 0; align-items: center; }
    input[type="email"], input[type="password"] { padding: 8px 10px; border: 1px solid #aaa; border-radius: 6px; min-width: 220px; }
    button { padding: 8px 12px; border: 1px solid #888; border-radius: 6px; cursor: pointer; background: #f6f6f6; }
    button:hover { background: #eaeaea; }
    pre { background: #111; color: #eee; padding: 12px; border-radius: 8px; overflow-x: auto; font-size: 12px; }
    .card { border: 1px solid #ddd; border-radius: 8px; padding: 12px; margin: 10px 0; }
    .badge { display: inline-block; padding: 2px 8px; border-radius: 99px; background: #e8eefc; font-size: 12px; font-weight: 600; }
    .error { color: #b00020; font-size: 13px; margin-top: 6px; }
    .qr { max-width: 240px; border: 1px solid #ccc; border-radius: 8px; margin-top: 8px; background: #fff; }
    .hidden { display: none; }
  </style>
</head>
<body>
  <h1>Payment Pipeline Admin Console</h1>
  <div id="loginBox" class="card">
    <h2>Admin Sign In</h2>
    <p class="muted">Create an admin account first with <code>npm run seed-admin</code>.</p>
    <form onsubmit="loginAdmin(event)">
      <div class="row">
        <input id="email" type="email" placeholder="admin@example.com" required />
        <input id="password" type="password" placeholder="Password" required />
        <button type="submit">Sign In</button>
      </div>
    </form>
    <div id="loginError" class="error"></div>
  </div>

  <div id="consoleBox" class="hidden">
    <div class="row" style="justify-content: space-between;">
      <div id="health" class="muted">Checking status...</div>
      <div class="row">
        <span id="whoami" class="badge"></span>
        <button onclick="logoutAdmin()">Sign Out</button>
      </div>
    </div>
    <div class="row">
      <label><input type="radio" name="mode" value="upi_qr" checked /> <strong>UPI QR</strong> (GPay / PhonePe / Paytm)</label>
      <label><input type="radio" name="mode" value="payment_link" /> Payment Link (Web / Test Mode)</label>
    </div>
    <div class="row" id="catalog"></div>
    <div class="row">
      <button onclick="createRandomOrder()">Random ₹1–₹200 Order</button>
      <button onclick="runReconcile()">Run Reconciliation</button>
      <button onclick="refreshAll()">Refresh</button>
    </div>
    <h2>Orders</h2>
    <div id="orders">Loading...</div>
    <h2>Recent Webhook Events</h2>
    <pre id="webhooks">Loading...</pre>
  </div>

  <script>
    const TOKEN_KEY = 'admin_session_tokens';
    let qrBlobUrls = [];

    function esc(v) {
      return String(v ?? '').replace(/[&<>"']/g, (c) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
    }
    function getSession() {
      try { return JSON.parse(sessionStorage.getItem(TOKEN_KEY) || 'null'); } catch { return null; }
    }
    function saveSession(session) {
      if (session) sessionStorage.setItem(TOKEN_KEY, JSON.stringify(session));
      else sessionStorage.removeItem(TOKEN_KEY);
    }
    function selectedMode() {
      const el = document.querySelector('input[name="mode"]:checked');
      return el ? el.value : 'upi_qr';
    }
    function showLogin(msg) {
      document.getElementById('loginBox').classList.remove('hidden');
      document.getElementById('consoleBox').classList.add('hidden');
      document.getElementById('loginError').textContent = msg || '';
    }
    function showConsole(user) {
      document.getElementById('loginBox').classList.add('hidden');
      document.getElementById('consoleBox').classList.remove('hidden');
      document.getElementById('whoami').textContent = user.email + ' (' + user.role + ')';
    }
    async function tryRefresh() {
      const s = getSession();
      if (!s || !s.refreshToken) return false;
      const r = await fetch('/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken: s.refreshToken, deviceLabel: 'Admin Web Console' }),
      });
      if (!r.ok) { saveSession(null); return false; }
      const d = await r.json();
      if (d.user.role !== 'admin') { saveSession(null); return false; }
      saveSession({ accessToken: d.accessToken, refreshToken: d.refreshToken, user: d.user });
      return true;
    }
    async function authFetch(url, opts = {}, retry = true) {
      const s = getSession();
      const headers = { ...(opts.headers || {}) };
      if (s?.accessToken) headers['Authorization'] = 'Bearer ' + s.accessToken;
      const r = await fetch(url, { ...opts, headers });
      if (r.status === 401 && retry && (await tryRefresh())) {
        return authFetch(url, opts, false);
      }
      return r;
    }
    async function api(url, opts) {
      const r = await authFetch(url, opts);
      const d = await r.json();
      if (r.status === 401) { saveSession(null); showLogin('Session expired. Please sign in again.'); throw new Error('Unauthorized'); }
      if (!r.ok) throw new Error(d.error || 'Request failed');
      return d;
    }
    async function loginAdmin(event) {
      event.preventDefault();
      document.getElementById('loginError').textContent = '';
      const email = document.getElementById('email').value.trim();
      const password = document.getElementById('password').value;
      const r = await fetch('/auth/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password, deviceLabel: 'Admin Web Console' }),
      });
      const d = await r.json();
      if (!r.ok) { document.getElementById('loginError').textContent = d.error || 'Sign in failed'; return; }
      if (d.user.role !== 'admin') {
        await fetch('/auth/logout', { method: 'POST', headers: { Authorization: 'Bearer ' + d.accessToken } });
        document.getElementById('loginError').textContent = 'Admin account required for the browser console.';
        return;
      }
      saveSession({ accessToken: d.accessToken, refreshToken: d.refreshToken, user: d.user });
      document.getElementById('password').value = '';
      showConsole(d.user);
      refreshAll();
    }
    async function logoutAdmin() {
      const s = getSession();
      if (s?.accessToken) {
        await fetch('/auth/logout', { method: 'POST', headers: { Authorization: 'Bearer ' + s.accessToken } }).catch(() => {});
      }
      saveSession(null);
      showLogin('');
    }
    async function createOrder(body) {
      try {
        const res = await api('/orders', {
          method: 'POST',
          headers: {'Content-Type':'application/json'},
          body: JSON.stringify({ ...body, mode: selectedMode() })
        });
        alert('Created ' + res.order.id + ' (' + res.order.paymentMode + ', ₹' + res.order.amountRupees + ')');
        refreshAll();
      } catch (e) { if (e.message !== 'Unauthorized') alert(e.message); }
    }
    function createRandomOrder() { createOrder({ random: true }); }
    async function runReconcile() {
      try {
        const res = await api('/reconcile', { method: 'POST' });
        alert('Checked ' + res.checkedCount + ', fixed ' + res.fixedCount + ', mismatches ' + res.mismatchCount);
        refreshAll();
      } catch (e) { if (e.message !== 'Unauthorized') alert(e.message); }
    }
    async function refundOrder(id, defaultRupees) {
      const amt = prompt('Refund amount in ₹ (leave blank for remaining ₹' + defaultRupees + '):', '');
      if (amt === null) return;
      const body = amt.trim() ? { amountRupees: Number(amt), reason: 'manual_test' } : { reason: 'manual_test' };
      try {
        await api('/orders/' + id + '/refund', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(body) });
        refreshAll();
      } catch (e) { if (e.message !== 'Unauthorized') alert(e.message); }
    }
    async function loadQrPreviews(orders) {
      qrBlobUrls.forEach((u) => URL.revokeObjectURL(u));
      qrBlobUrls = [];
      for (const o of orders) {
        if (o.paymentMode === 'upi_qr' && o.qrImageUrl && o.status === 'PENDING_PAYMENT') {
          const img = document.getElementById('qr-' + o.id);
          if (!img) continue;
          const r = await authFetch('/orders/' + o.id + '/qr-image');
          if (r.ok) {
            const url = URL.createObjectURL(await r.blob());
            qrBlobUrls.push(url);
            img.src = url;
          }
        }
      }
    }
    async function refreshAll() {
      try {
        const [h, cat, ord, wh] = await Promise.all([
          api('/health'), api('/catalog'), api('/orders'), api('/webhook-events')
        ]);
        document.getElementById('health').textContent =
          'Mode: ' + h.keyMode +
          ' | Razorpay keys: ' + (h.razorpayConfigured ? 'CONFIGURED' : 'MISSING (.env)') +
          ' | Webhook secret: ' + (h.webhookSecretConfigured ? 'CONFIGURED' : 'MISSING (.env)');
        document.getElementById('catalog').innerHTML = cat.items.map(i =>
          '<button onclick="createOrder({itemId:\'' + i.id + '\'})">' + esc(i.name) + ' (₹' + esc(i.amountRupees) + ')</button>'
        ).join('');
        document.getElementById('orders').innerHTML = ord.orders.length ? ord.orders.map(o =>
          '<div class="card">' +
            '<strong>' + esc(o.itemName) + '</strong> — ₹' + esc(o.amountRupees) + ' ' +
            '<span class="badge">' + esc(o.paymentMode) + '</span> ' +
            '<span class="badge">' + esc(o.status) + '</span><br>' +
            '<span class="muted">ID: ' + esc(o.id) +
            ' | Owner: ' + esc(o.userId || 'legacy') +
            ' | QR: ' + esc(o.gatewayQrId || '-') +
            ' | Link: ' + esc(o.gatewayLinkId || '-') +
            ' | Payment: ' + esc(o.gatewayPaymentId || '-') +
            ' | Refunded: ₹' + esc(o.refundedRupees) + '</span><br>' +
            (o.paymentMode === 'upi_qr' && o.qrImageUrl && o.status === 'PENDING_PAYMENT'
              ? '<img id="qr-' + esc(o.id) + '" class="qr" alt="UPI QR" /><br>'
              : '') +
            (o.paymentUrl ? '<a href="' + esc(o.paymentUrl) + '" target="_blank" rel="noopener">Open Payment Link</a> ' : '') +
            (['PAID','PARTIALLY_REFUNDED'].includes(o.status) && o.refundablePaise > 0
              ? '<button onclick="refundOrder(\'' + esc(o.id) + '\',' + Number(o.refundablePaise/100) + ')">Refund</button>' : '') +
          '</div>'
        ).join('') : '<div class="muted">No orders yet.</div>';
        document.getElementById('webhooks').textContent = JSON.stringify(wh.events.slice(0, 10), null, 2);
        loadQrPreviews(ord.orders);
      } catch (e) {
        if (e.message !== 'Unauthorized') document.getElementById('health').textContent = e.message;
      }
    }
    const existing = getSession();
    if (existing?.user?.role === 'admin') { showConsole(existing.user); refreshAll(); }
    else { showLogin(''); }
  </script>
</body>
</html>`;

export function createApp({
  db,
  config,
  razorpayClient,
  authRateLimiter = createRateLimiter({ maxAttempts: 10, windowMs: 15 * 60 * 1000 }),
  tokenOptions = {},
}) {
  function requireAuth(req, res) {
    const auth = authenticateRequest(db, req.headers.authorization);
    if (!auth) {
      sendJson(res, 401, { error: 'Authentication required.' });
      return null;
    }
    return auth;
  }

  function requireAdmin(req, res) {
    const auth = requireAuth(req, res);
    if (!auth) return null;
    if (auth.user.role !== 'admin') {
      sendJson(res, 403, { error: 'Admin access required.' });
      return null;
    }
    return auth;
  }

  return http.createServer(async (req, res) => {
    const reqUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = reqUrl.pathname;
    const method = req.method || 'GET';

    if (method === 'OPTIONS') {
      res.writeHead(204, CORS_HEADERS);
      res.end();
      return;
    }

    try {
      // --- Public endpoints ---
      if (method === 'GET' && pathname === '/') {
        sendHtml(res, 200, TEST_CONSOLE_HTML);
        return;
      }

      if (method === 'GET' && pathname === '/health') {
        const keyMode = config.razorpayKeyId?.startsWith('rzp_live_')
          ? 'LIVE'
          : config.razorpayKeyId?.startsWith('rzp_test_')
            ? 'TEST'
            : 'UNSET';
        sendJson(res, 200, {
          ok: true,
          keyMode,
          razorpayConfigured: Boolean(razorpayClient),
          webhookSecretConfigured: config.webhookSecretConfigured,
        });
        return;
      }

      if (method === 'GET' && pathname === '/catalog') {
        sendJson(res, 200, {
          items: CATALOG,
          supportedModes: ['upi_qr', 'payment_link'],
          defaultMode: 'upi_qr',
          randomTestOrder: { enabled: true, minRupees: 1, maxRupees: 200 },
        });
        return;
      }

      // --- Authentication endpoints ---
      if (method === 'POST' && pathname === '/auth/register') {
        const rawBody = await readRawBody(req);
        const body = parseJsonBody(rawBody);
        const email = normalizeEmail(body.email);
        const displayName = String(body.displayName || '').trim().slice(0, 60);
        const password = body.password;
        const ip = getClientIp(req);

        if (!authRateLimiter.check(`register:${ip}`)) {
          sendJson(res, 429, { error: 'Too many requests. Please try again later.' });
          return;
        }
        if (!isValidEmail(email)) {
          sendJson(res, 400, { error: 'Enter a valid email address.' });
          return;
        }
        if (!displayName) {
          sendJson(res, 400, { error: 'Enter your name.' });
          return;
        }
        const pwErr = validatePassword(password);
        if (pwErr) {
          sendJson(res, 400, { error: pwErr });
          return;
        }

        const existing = db.prepare('SELECT id FROM users WHERE email = ?').get(email);
        if (existing) {
          sendJson(res, 409, { error: 'An account with this email already exists.' });
          return;
        }

        const userId = makeUserId();
        const ts = nowIso();
        const passwordHash = await hashPassword(password);
        // Always register as 'customer' — ignore any role passed by the client.
        db.prepare(
          `INSERT INTO users (id, email, display_name, password_hash, role, is_active, created_at, updated_at)
           VALUES (?, ?, ?, ?, 'customer', 1, ?, ?)`,
        ).run(userId, email, displayName, passwordHash, ts, ts);

        const tokens = issueSession(db, {
          userId,
          deviceLabel: body.deviceLabel ?? null,
          ...tokenOptions,
        });
        const user = mapUserRow(db.prepare('SELECT * FROM users WHERE id = ?').get(userId));

        sendJson(res, 201, { user, ...tokens });
        return;
      }

      if (method === 'POST' && pathname === '/auth/login') {
        const rawBody = await readRawBody(req);
        const body = parseJsonBody(rawBody);
        const email = normalizeEmail(body.email);
        const password = body.password;
        const ip = getClientIp(req);

        if (!authRateLimiter.check(`login:${ip}:${email}`)) {
          sendJson(res, 429, { error: 'Too many login attempts. Please try again later.' });
          return;
        }
        if (!email || typeof password !== 'string') {
          sendJson(res, 401, { error: 'Invalid email or password.' });
          return;
        }

        const userRow = db.prepare('SELECT * FROM users WHERE email = ?').get(email);
        const passwordValid = userRow ? await verifyPassword(password, userRow.password_hash) : false;

        if (!userRow || !userRow.is_active || !passwordValid) {
          sendJson(res, 401, { error: 'Invalid email or password.' });
          return;
        }

        const tokens = issueSession(db, {
          userId: userRow.id,
          deviceLabel: body.deviceLabel ?? null,
          ...tokenOptions,
        });

        sendJson(res, 200, { user: mapUserRow(userRow), ...tokens });
        return;
      }

      if (method === 'POST' && pathname === '/auth/refresh') {
        const rawBody = await readRawBody(req);
        const body = parseJsonBody(rawBody);
        const result = rotateRefreshToken(db, body.refreshToken, {
          deviceLabel: body.deviceLabel ?? null,
          ...tokenOptions,
        });

        if (!result.ok) {
          sendJson(res, 401, { error: result.error });
          return;
        }

        sendJson(res, 200, { user: result.user, ...result.tokens });
        return;
      }

      if (method === 'POST' && pathname === '/auth/logout') {
        const auth = requireAuth(req, res);
        if (!auth) return;
        revokeSession(db, auth.sessionId);
        sendJson(res, 200, { ok: true });
        return;
      }

      if (method === 'GET' && pathname === '/auth/me') {
        const auth = requireAuth(req, res);
        if (!auth) return;
        sendJson(res, 200, { user: auth.user });
        return;
      }

      // --- Authenticated Orders endpoints ---
      if (method === 'GET' && pathname === '/orders') {
        const auth = requireAuth(req, res);
        if (!auth) return;

        const rows =
          auth.user.role === 'admin'
            ? db.prepare('SELECT * FROM orders ORDER BY created_at DESC LIMIT 100').all()
            : db
                .prepare('SELECT * FROM orders WHERE user_id = ? ORDER BY created_at DESC LIMIT 100')
                .all(auth.user.id);

        const orders = rows.map((row) => {
          const refunds = db
            .prepare('SELECT * FROM refunds WHERE order_id = ? ORDER BY created_at DESC')
            .all(row.id);
          return mapOrderRow(row, refunds);
        });
        sendJson(res, 200, { orders });
        return;
      }

      const qrImageMatch = pathname.match(/^\/orders\/([^/]+)\/qr-image$/);
      if (method === 'GET' && qrImageMatch) {
        const auth = requireAuth(req, res);
        if (!auth) return;

        if (!razorpayClient) {
          sendJson(res, 503, { error: 'Razorpay API keys are not configured.' });
          return;
        }
        const orderId = decodeURIComponent(qrImageMatch[1]);
        const row = db.prepare('SELECT user_id, qr_image_url FROM orders WHERE id = ?').get(orderId);
        if (!row) {
          sendJson(res, 404, { error: 'Order not found' });
          return;
        }
        if (auth.user.role !== 'admin' && row.user_id !== auth.user.id) {
          sendJson(res, 403, { error: 'Forbidden' });
          return;
        }
        if (!row.qr_image_url) {
          sendJson(res, 404, { error: 'This order has no Razorpay QR image URL.' });
          return;
        }
        const { contentType, buffer } = await razorpayClient.fetchImage(row.qr_image_url);
        res.writeHead(200, {
          'Content-Type': contentType,
          'Cache-Control': 'private, max-age=300',
          ...CORS_HEADERS,
        });
        res.end(buffer);
        return;
      }

      const orderDetailMatch = pathname.match(/^\/orders\/([^/]+)$/);
      if (method === 'GET' && orderDetailMatch) {
        const auth = requireAuth(req, res);
        if (!auth) return;

        const orderId = decodeURIComponent(orderDetailMatch[1]);
        const order = getOrderWithRefunds(db, orderId);
        if (!order) {
          sendJson(res, 404, { error: 'Order not found' });
          return;
        }
        if (auth.user.role !== 'admin' && order.userId !== auth.user.id) {
          sendJson(res, 403, { error: 'Forbidden' });
          return;
        }
        const events =
          auth.user.role === 'admin'
            ? db
                .prepare(
                  `SELECT event_id AS eventId, event_type AS eventType, signature_valid AS signatureValid,
                          outcome, received_at AS receivedAt
                   FROM webhook_events
                   WHERE order_id = ?
                   ORDER BY id DESC`,
                )
                .all(orderId)
            : [];
        sendJson(res, 200, { order, events });
        return;
      }

      if (method === 'POST' && pathname === '/orders') {
        const auth = requireAuth(req, res);
        if (!auth) return;

        if (!razorpayClient) {
          sendJson(res, 503, {
            error: 'Razorpay API keys are not configured. Set RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET in .env and restart.',
          });
          return;
        }

        const rawBody = await readRawBody(req);
        const body = parseJsonBody(rawBody);
        const paymentMode = body.mode === 'payment_link' ? 'payment_link' : 'upi_qr';

        let item;
        if (body.random === true) {
          item = createRandomTestItem();
        } else if (body.itemId) {
          item = findCatalogItem(String(body.itemId));
          if (!item) {
            sendJson(res, 400, { error: `Unknown itemId: ${body.itemId}` });
            return;
          }
        } else if (body.amountRupees !== undefined) {
          const amt = Number(body.amountRupees);
          if (!Number.isInteger(amt) || amt < 1 || amt > 200) {
            sendJson(res, 400, { error: 'amountRupees must be an integer between 1 and 200.' });
            return;
          }
          item = {
            id: 'custom_test',
            name: String(body.itemName || `Test Order (₹${amt})`).slice(0, 80),
            description: 'Custom test payment order',
            amountRupees: amt,
            amountPaise: amt * 100,
            currency: 'INR',
          };
        } else {
          sendJson(res, 400, { error: 'Provide itemId, random: true, or amountRupees (1..200).' });
          return;
        }

        const orderId = makeOrderId();
        const ts = nowIso();
        db.prepare(
          `INSERT INTO orders (id, user_id, item_id, item_name, amount_paise, currency, status, payment_mode, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, 'CREATED', ?, ?, ?)`,
        ).run(orderId, auth.user.id, item.id, item.name, item.amountPaise, item.currency, paymentMode, ts, ts);

        try {
          if (paymentMode === 'upi_qr') {
            const qr = await razorpayClient.createQrCode({
              orderId,
              name: 'MyFirstApp Store',
              amountPaise: item.amountPaise,
              description: `${item.name} (${orderId})`,
            });

            db.prepare(
              `UPDATE orders
               SET status = 'PENDING_PAYMENT',
                   gateway_qr_id = ?,
                   qr_image_url = ?,
                   qr_content = ?,
                   updated_at = ?
               WHERE id = ?`,
            ).run(qr.id, qr.image_url ?? null, qr.image_content ?? null, nowIso(), orderId);
          } else {
            const link = await razorpayClient.createPaymentLink({
              orderId,
              amountPaise: item.amountPaise,
              currency: item.currency,
              description: item.name,
            });

            db.prepare(
              `UPDATE orders
               SET status = 'PENDING_PAYMENT', gateway_link_id = ?, payment_url = ?, updated_at = ?
               WHERE id = ?`,
            ).run(link.id, link.short_url, nowIso(), orderId);
          }

          sendJson(res, 201, { order: getOrderWithRefunds(db, orderId) });
        } catch (gatewayErr) {
          db.prepare(
            `UPDATE orders SET status = 'FAILED', mismatch_note = ?, updated_at = ? WHERE id = ?`,
          ).run(gatewayErr.message, nowIso(), orderId);
          sendJson(res, 502, {
            error: `Gateway error (${paymentMode}): ${gatewayErr.message}`,
            order: getOrderWithRefunds(db, orderId),
          });
        }
        return;
      }

      // --- Razorpay Webhook (HMAC-SHA256 verified, independent of Bearer auth) ---
      if (method === 'POST' && pathname === '/webhooks/razorpay') {
        const rawBody = await readRawBody(req);
        const signature = req.headers['x-razorpay-signature'];
        const eventIdHeader = req.headers['x-razorpay-event-id'];
        const payload = parseJsonBody(rawBody);
        const eventType = String(payload?.event || 'unknown');
        const eventId =
          typeof eventIdHeader === 'string' && eventIdHeader.trim()
            ? eventIdHeader.trim()
            : `sha_${crypto.createHash('sha256').update(rawBody).digest('hex').slice(0, 24)}`;

        const isValidSig = verifyWebhookSignature(rawBody, signature, config.razorpayWebhookSecret);
        if (!isValidSig) {
          const invalidKey = `${eventId}:invalid:${Date.now()}`;
          db.prepare(
            `INSERT INTO webhook_events (event_id, event_type, signature_valid, outcome, payload_json, received_at)
             VALUES (?, ?, 0, 'INVALID_SIGNATURE', ?, ?)`,
          ).run(invalidKey, eventType, rawBody.toString('utf8'), nowIso());

          sendJson(res, 401, { error: 'Invalid webhook signature' });
          return;
        }

        const existing = db
          .prepare('SELECT id FROM webhook_events WHERE event_id = ?')
          .get(eventId);
        if (existing) {
          sendJson(res, 200, { received: true, duplicate: true, eventId });
          return;
        }

        const order = findOrderForWebhook(db, payload);
        let outcome = 'IGNORED_UNMATCHED';

        if (order) {
          const qrEntity = payload?.payload?.qr_code?.entity;
          const plEntity = payload?.payload?.payment_link?.entity;
          const payEntity = payload?.payload?.payment?.entity;
          const refEntity = payload?.payload?.refund?.entity;

          if (eventType === 'qr_code.credited') {
            const paidPaise = Number(payEntity?.amount ?? qrEntity?.total_amount_paid ?? order.amount_paise);
            const paidCurrency = String(payEntity?.currency ?? order.currency);
            if (paidPaise !== order.amount_paise || paidCurrency !== order.currency) {
              db.prepare('UPDATE orders SET mismatch_note = ?, updated_at = ? WHERE id = ?').run(
                `QR mismatch: expected ${order.amount_paise} ${order.currency}, got ${paidPaise} ${paidCurrency}`,
                nowIso(),
                order.id,
              );
              outcome = 'AMOUNT_MISMATCH';
            } else {
              const nextStatus = ['PARTIALLY_REFUNDED', 'REFUNDED', 'REFUND_INITIATED'].includes(order.status)
                ? order.status
                : 'PAID';
              db.prepare(
                `UPDATE orders
                 SET status = ?,
                     gateway_qr_id = COALESCE(?, gateway_qr_id),
                     gateway_payment_id = COALESCE(?, gateway_payment_id),
                     gateway_order_id = COALESCE(?, gateway_order_id),
                     updated_at = ?
                 WHERE id = ?`,
              ).run(
                nextStatus,
                qrEntity?.id ?? null,
                payEntity?.id ?? null,
                payEntity?.order_id ?? null,
                nowIso(),
                order.id,
              );
              outcome = `ORDER_${nextStatus}`;
            }
          } else if (eventType === 'qr_code.closed') {
            if (order.status === 'PENDING_PAYMENT' || order.status === 'CREATED') {
              db.prepare("UPDATE orders SET status = 'EXPIRED', updated_at = ? WHERE id = ?").run(
                nowIso(),
                order.id,
              );
              outcome = 'ORDER_EXPIRED';
            } else {
              outcome = 'IGNORED_ALREADY_SETTLED';
            }
          } else if (eventType === 'payment_link.paid') {
            const paidPaise = Number(plEntity?.amount_paid ?? payEntity?.amount ?? order.amount_paise);
            const paidCurrency = String(plEntity?.currency ?? payEntity?.currency ?? order.currency);
            if (paidPaise !== order.amount_paise || paidCurrency !== order.currency) {
              db.prepare(
                `UPDATE orders SET mismatch_note = ?, updated_at = ? WHERE id = ?`,
              ).run(
                `Webhook mismatch: expected ${order.amount_paise} ${order.currency}, got ${paidPaise} ${paidCurrency}`,
                nowIso(),
                order.id,
              );
              outcome = 'AMOUNT_MISMATCH';
            } else {
              const paymentId = payEntity?.id || order.gateway_payment_id;
              const gwOrderId = payEntity?.order_id || order.gateway_order_id;
              const nextStatus = ['PARTIALLY_REFUNDED', 'REFUNDED', 'REFUND_INITIATED'].includes(order.status)
                ? order.status
                : 'PAID';
              db.prepare(
                `UPDATE orders
                 SET status = ?, gateway_payment_id = COALESCE(?, gateway_payment_id),
                     gateway_order_id = COALESCE(?, gateway_order_id), updated_at = ?
                 WHERE id = ?`,
              ).run(nextStatus, paymentId, gwOrderId, nowIso(), order.id);
              outcome = `ORDER_${nextStatus}`;
            }
          } else if (eventType === 'payment.captured') {
            const paidPaise = Number(payEntity?.amount ?? order.amount_paise);
            const paidCurrency = String(payEntity?.currency ?? order.currency);
            if (paidPaise !== order.amount_paise || paidCurrency !== order.currency) {
              db.prepare(
                `UPDATE orders SET mismatch_note = ?, updated_at = ? WHERE id = ?`,
              ).run(
                `Captured mismatch: expected ${order.amount_paise} ${order.currency}, got ${paidPaise} ${paidCurrency}`,
                nowIso(),
                order.id,
              );
              outcome = 'AMOUNT_MISMATCH';
            } else {
              const nextStatus = ['PARTIALLY_REFUNDED', 'REFUNDED', 'REFUND_INITIATED'].includes(order.status)
                ? order.status
                : 'PAID';
              db.prepare(
                `UPDATE orders
                 SET status = ?, gateway_payment_id = COALESCE(?, gateway_payment_id),
                     gateway_order_id = COALESCE(?, gateway_order_id), updated_at = ?
                 WHERE id = ?`,
              ).run(nextStatus, payEntity?.id ?? null, payEntity?.order_id ?? null, nowIso(), order.id);
              outcome = `ORDER_${nextStatus}`;
            }
          } else if (eventType === 'payment.failed') {
            if (order.status === 'PENDING_PAYMENT' || order.status === 'CREATED') {
              db.prepare(
                `UPDATE orders SET status = 'FAILED', gateway_payment_id = COALESCE(?, gateway_payment_id), updated_at = ? WHERE id = ?`,
              ).run(payEntity?.id ?? null, nowIso(), order.id);
              outcome = 'ORDER_FAILED';
            } else {
              outcome = 'IGNORED_ALREADY_SETTLED';
            }
          } else if (eventType === 'refund.processed' || eventType === 'refund.created' || eventType === 'refund.failed') {
            const gatewayRefundId = refEntity?.id;
            const refAmountPaise = Number(refEntity?.amount ?? 0);
            const mappedStatus =
              eventType === 'refund.processed'
                ? 'processed'
                : eventType === 'refund.failed'
                  ? 'failed'
                  : 'pending';

            if (gatewayRefundId) {
              const existingRefund = db
                .prepare('SELECT id FROM refunds WHERE gateway_refund_id = ?')
                .get(gatewayRefundId);
              if (existingRefund) {
                db.prepare(
                  'UPDATE refunds SET status = ?, updated_at = ? WHERE id = ?',
                ).run(mappedStatus, nowIso(), existingRefund.id);
              } else if (refAmountPaise > 0) {
                const ts = nowIso();
                db.prepare(
                  `INSERT INTO refunds (id, order_id, gateway_refund_id, amount_paise, status, reason, created_at, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
                ).run(
                  makeRefundId(),
                  order.id,
                  gatewayRefundId,
                  refAmountPaise,
                  mappedStatus,
                  refEntity?.notes?.reason || 'webhook',
                  ts,
                  ts,
                );
              }
              const derived = deriveOrderStatusFromRefunds(db, order.id);
              outcome = `REFUND_${mappedStatus.toUpperCase()}_${derived?.status ?? ''}`;
            } else {
              outcome = 'IGNORED_NO_REFUND_ID';
            }
          } else {
            outcome = 'IGNORED_EVENT_TYPE';
          }
        }

        db.prepare(
          `INSERT INTO webhook_events (event_id, event_type, signature_valid, outcome, order_id, payload_json, received_at)
           VALUES (?, ?, 1, ?, ?, ?, ?)`,
        ).run(eventId, eventType, outcome, order?.id ?? null, rawBody.toString('utf8'), nowIso());

        sendJson(res, 200, { received: true, duplicate: false, eventId, outcome, orderId: order?.id ?? null });
        return;
      }

      // --- Admin-only endpoints ---
      const refundMatch = pathname.match(/^\/orders\/([^/]+)\/refund$/);
      if (method === 'POST' && refundMatch) {
        if (!requireAdmin(req, res)) return;

        if (!razorpayClient) {
          sendJson(res, 503, { error: 'Razorpay API keys are not configured.' });
          return;
        }

        const orderId = decodeURIComponent(refundMatch[1]);
        const row = db.prepare('SELECT * FROM orders WHERE id = ?').get(orderId);
        if (!row) {
          sendJson(res, 404, { error: 'Order not found' });
          return;
        }
        if (!row.gateway_payment_id) {
          sendJson(res, 400, { error: 'Order has no captured payment_id yet. Run Reconcile or wait for webhook.' });
          return;
        }
        if (!['PAID', 'PARTIALLY_REFUNDED', 'REFUND_INITIATED'].includes(row.status)) {
          sendJson(res, 400, { error: `Order status '${row.status}' is not refundable.` });
          return;
        }

        const rawBody = await readRawBody(req);
        const body = parseJsonBody(rawBody);

        const reservedPaise = db
          .prepare(
            `SELECT COALESCE(SUM(amount_paise), 0) AS total
             FROM refunds
             WHERE order_id = ? AND status IN ('pending', 'processed')`,
          )
          .get(orderId).total;

        const maxRefundablePaise = row.amount_paise - reservedPaise;
        if (maxRefundablePaise <= 0) {
          sendJson(res, 400, { error: 'Order is already fully refunded (or refund is pending).' });
          return;
        }

        const requestedPaise =
          body.amountRupees !== undefined
            ? Math.round(Number(body.amountRupees) * 100)
            : maxRefundablePaise;

        if (!Number.isInteger(requestedPaise) || requestedPaise < 100) {
          sendJson(res, 400, { error: 'Minimum refund amount is ₹1 (100 paise).' });
          return;
        }
        if (requestedPaise > maxRefundablePaise) {
          sendJson(res, 400, {
            error: `Refund exceeds remaining refundable balance (₹${(maxRefundablePaise / 100).toFixed(2)}).`,
          });
          return;
        }

        const reason = String(body.reason || 'test_refund').slice(0, 120);
        const gwRefund = await razorpayClient.createRefund({
          paymentId: row.gateway_payment_id,
          amountPaise: requestedPaise,
          notes: { local_order_id: orderId, reason },
        });

        const mappedStatus =
          gwRefund.status === 'processed'
            ? 'processed'
            : gwRefund.status === 'failed'
              ? 'failed'
              : 'pending';

        const refundId = makeRefundId();
        const ts = nowIso();
        db.prepare(
          `INSERT INTO refunds (id, order_id, gateway_refund_id, amount_paise, status, reason, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(refundId, orderId, gwRefund.id, requestedPaise, mappedStatus, reason, ts, ts);

        deriveOrderStatusFromRefunds(db, orderId);

        sendJson(res, 201, { order: getOrderWithRefunds(db, orderId) });
        return;
      }

      if (method === 'POST' && pathname === '/reconcile') {
        if (!requireAdmin(req, res)) return;

        if (!razorpayClient) {
          sendJson(res, 503, { error: 'Razorpay API keys are not configured.' });
          return;
        }

        const includeAll = reqUrl.searchParams.get('all') === 'true';
        const candidates = includeAll
          ? db.prepare('SELECT * FROM orders WHERE gateway_link_id IS NOT NULL OR gateway_qr_id IS NOT NULL').all()
          : db
              .prepare(
                `SELECT * FROM orders
                 WHERE (gateway_link_id IS NOT NULL OR gateway_qr_id IS NOT NULL)
                   AND status IN ('PENDING_PAYMENT', 'FAILED', 'REFUND_INITIATED', 'PARTIALLY_REFUNDED')`,
              )
              .all();

        let fixedCount = 0;
        let mismatchCount = 0;
        const details = [];

        for (const order of candidates) {
          try {
            if (order.gateway_qr_id) {
              const qr = await razorpayClient.fetchQrCode(order.gateway_qr_id);
              const paymentsResp = await razorpayClient.fetchQrPayments(order.gateway_qr_id);
              const items = Array.isArray(paymentsResp?.items) ? paymentsResp.items : [];
              const captured = items.find((p) => p.status === 'captured') || items[0] || null;
              const paidPaise = Number(captured?.amount ?? qr.payments_amount_received ?? qr.total_amount_paid ?? 0);

              if (captured && (captured.status === 'captured' || paidPaise > 0)) {
                if (paidPaise !== order.amount_paise) {
                  mismatchCount += 1;
                  const note = `Reconcile QR mismatch: expected ${order.amount_paise}, gateway paid ${paidPaise}`;
                  db.prepare('UPDATE orders SET mismatch_note = ?, updated_at = ? WHERE id = ?').run(
                    note,
                    nowIso(),
                    order.id,
                  );
                  details.push({ orderId: order.id, action: 'MISMATCH', note });
                } else if (order.status === 'PENDING_PAYMENT' || order.status === 'FAILED' || !order.gateway_payment_id) {
                  const nextStatus =
                    order.status === 'PENDING_PAYMENT' || order.status === 'FAILED' ? 'PAID' : order.status;
                  db.prepare(
                    `UPDATE orders
                     SET status = ?, gateway_payment_id = COALESCE(?, gateway_payment_id), updated_at = ?
                     WHERE id = ?`,
                  ).run(nextStatus, captured.id ?? null, nowIso(), order.id);
                  fixedCount += 1;
                  details.push({ orderId: order.id, action: 'HEALED_TO_PAID', paymentId: captured.id });
                }
              } else if (qr.status === 'closed' && order.status === 'PENDING_PAYMENT') {
                db.prepare("UPDATE orders SET status = 'EXPIRED', updated_at = ? WHERE id = ?").run(
                  nowIso(),
                  order.id,
                );
                fixedCount += 1;
                details.push({ orderId: order.id, action: 'MARKED_EXPIRED' });
              }
            } else if (order.gateway_link_id) {
              const link = await razorpayClient.fetchPaymentLink(order.gateway_link_id);
              if (link.status === 'paid') {
                const paidPaise = Number(link.amount_paid ?? 0);
                const firstPayment = Array.isArray(link.payments) ? link.payments[0] : null;
                const paymentId = firstPayment?.payment_id || order.gateway_payment_id;

                if (paidPaise !== order.amount_paise) {
                  mismatchCount += 1;
                  const note = `Reconcile mismatch: expected ${order.amount_paise}, gateway paid ${paidPaise}`;
                  db.prepare('UPDATE orders SET mismatch_note = ?, updated_at = ? WHERE id = ?').run(
                    note,
                    nowIso(),
                    order.id,
                  );
                  details.push({ orderId: order.id, action: 'MISMATCH', note });
                } else if (order.status === 'PENDING_PAYMENT' || order.status === 'FAILED' || !order.gateway_payment_id) {
                  const nextStatus =
                    order.status === 'PENDING_PAYMENT' || order.status === 'FAILED'
                      ? 'PAID'
                      : order.status;
                  db.prepare(
                    `UPDATE orders
                     SET status = ?, gateway_payment_id = COALESCE(?, gateway_payment_id), updated_at = ?
                     WHERE id = ?`,
                  ).run(nextStatus, paymentId, nowIso(), order.id);
                  fixedCount += 1;
                  details.push({ orderId: order.id, action: 'HEALED_TO_PAID', paymentId });
                }
              } else if (link.status === 'expired' || link.status === 'cancelled') {
                if (order.status === 'PENDING_PAYMENT') {
                  db.prepare("UPDATE orders SET status = 'EXPIRED', updated_at = ? WHERE id = ?").run(
                    nowIso(),
                    order.id,
                  );
                  fixedCount += 1;
                  details.push({ orderId: order.id, action: 'MARKED_EXPIRED' });
                }
              }
            }

            const latestOrder = db.prepare('SELECT gateway_payment_id FROM orders WHERE id = ?').get(order.id);
            if (latestOrder?.gateway_payment_id) {
              const pendingRefunds = db
                .prepare("SELECT * FROM refunds WHERE order_id = ? AND status = 'pending' AND gateway_refund_id IS NOT NULL")
                .all(order.id);
              for (const ref of pendingRefunds) {
                const gwRef = await razorpayClient.fetchRefund(latestOrder.gateway_payment_id, ref.gateway_refund_id);
                if (gwRef.status === 'processed' || gwRef.status === 'failed') {
                  db.prepare('UPDATE refunds SET status = ?, updated_at = ? WHERE id = ?').run(
                    gwRef.status,
                    nowIso(),
                    ref.id,
                  );
                  deriveOrderStatusFromRefunds(db, order.id);
                  fixedCount += 1;
                  details.push({ orderId: order.id, refundId: ref.id, action: `REFUND_${gwRef.status.toUpperCase()}` });
                }
              }
            }
          } catch (err) {
            mismatchCount += 1;
            details.push({ orderId: order.id, action: 'ERROR', error: err.message });
          }
        }

        const ranAt = nowIso();
        db.prepare(
          `INSERT INTO reconciliation_runs (checked_count, fixed_count, mismatch_count, details_json, ran_at)
           VALUES (?, ?, ?, ?, ?)`,
        ).run(candidates.length, fixedCount, mismatchCount, JSON.stringify(details), ranAt);

        sendJson(res, 200, {
          checkedCount: candidates.length,
          fixedCount,
          mismatchCount,
          details,
          ranAt,
        });
        return;
      }

      if (method === 'GET' && pathname === '/reconciliation-runs') {
        if (!requireAdmin(req, res)) return;
        const runs = db
          .prepare('SELECT * FROM reconciliation_runs ORDER BY id DESC LIMIT 50')
          .all()
          .map((r) => ({
            id: r.id,
            checkedCount: r.checked_count,
            fixedCount: r.fixed_count,
            mismatchCount: r.mismatch_count,
            details: JSON.parse(r.details_json),
            ranAt: r.ran_at,
          }));
        sendJson(res, 200, { runs });
        return;
      }

      if (method === 'GET' && pathname === '/webhook-events') {
        if (!requireAdmin(req, res)) return;
        const events = db
          .prepare(
            `SELECT event_id AS eventId, event_type AS eventType, signature_valid AS signatureValid,
                    outcome, order_id AS orderId, received_at AS receivedAt
             FROM webhook_events
             ORDER BY id DESC
             LIMIT 100`,
          )
          .all()
          .map((e) => ({ ...e, signatureValid: Boolean(e.signatureValid) }));
        sendJson(res, 200, { events });
        return;
      }

      sendJson(res, 404, { error: 'Not found' });
    } catch (err) {
      const status = err.statusCode || 500;
      sendJson(res, status, { error: err.message || 'Internal server error' });
    }
  });
}
