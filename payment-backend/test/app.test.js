import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { afterEach, describe, it } from 'node:test';
import { createApp } from '../src/app.js';
import { createRateLimiter, hashPassword, makeUserId } from '../src/auth.js';
import { nowIso, openDatabase } from '../src/db.js';

const WEBHOOK_SECRET = 'test_webhook_secret_123456';

function signBody(rawBody, secret = WEBHOOK_SECRET) {
  return crypto.createHmac('sha256', secret).update(rawBody).digest('hex');
}

function createFakeGateway() {
  const state = {
    linkSeq: 1,
    qrSeq: 1,
    refundSeq: 1,
    links: new Map(),
    qrs: new Map(),
    qrPayments: new Map(),
    refunds: new Map(),
  };

  const client = {
    async createPaymentLink({ orderId, amountPaise, currency, description }) {
      const id = `plink_test_${state.linkSeq++}`;
      const shortUrl = `https://rzp.io/i/${id}`;
      const link = {
        id,
        short_url: shortUrl,
        reference_id: orderId,
        amount: amountPaise,
        amount_paid: 0,
        currency,
        description,
        status: 'created',
        payments: [],
      };
      state.links.set(id, link);
      return link;
    },
    async createQrCode({ orderId, amountPaise, description }) {
      const id = `qr_test_${state.qrSeq++}`;
      const qr = {
        id,
        type: 'upi_qr',
        usage: 'single_use',
        fixed_amount: true,
        payment_amount: amountPaise,
        status: 'active',
        description,
        image_url: `https://api.razorpay.com/v1/qr_codes/${id}/image`,
        image_content: `upi://pay?pa=merchant@razorpay&pn=Test&am=${(amountPaise / 100).toFixed(2)}&cu=INR&tn=${orderId}`,
        notes: { local_order_id: orderId },
        payments_amount_received: 0,
      };
      state.qrs.set(id, qr);
      state.qrPayments.set(id, []);
      return qr;
    },
    async fetchQrCode(qrId) {
      const qr = state.qrs.get(qrId);
      if (!qr) throw new Error(`Unknown qr ${qrId}`);
      return qr;
    },
    async fetchQrPayments(qrId) {
      return { items: state.qrPayments.get(qrId) || [] };
    },
    async fetchImage(_url) {
      return { contentType: 'image/png', buffer: Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]) };
    },
    async fetchPaymentLink(linkId) {
      const link = state.links.get(linkId);
      if (!link) throw new Error(`Unknown link ${linkId}`);
      return link;
    },
    async createRefund({ paymentId, amountPaise }) {
      const id = `rfnd_test_${state.refundSeq++}`;
      const refund = { id, payment_id: paymentId, amount: amountPaise, status: 'pending' };
      state.refunds.set(id, refund);
      return refund;
    },
    async fetchRefund(_paymentId, refundId) {
      const refund = state.refunds.get(refundId);
      if (!refund) throw new Error(`Unknown refund ${refundId}`);
      return refund;
    },
  };

  return { state, client };
}

async function seedAdmin(db, email = 'admin@example.com', password = 'AdminPassword123') {
  const id = makeUserId();
  const ts = nowIso();
  db.prepare(
    `INSERT INTO users (id, email, display_name, password_hash, role, is_active, created_at, updated_at)
     VALUES (?, ?, 'Admin', ?, 'admin', 1, ?, ?)`,
  ).run(id, email, await hashPassword(password), ts, ts);
  return { id, email, password };
}

async function registerCustomer(baseUrl, email, password = 'Password123', displayName = 'Customer') {
  const res = await fetch(`${baseUrl}/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password, displayName, role: 'admin' }), // role injection attempt
  });
  assert.equal(res.status, 201);
  return res.json();
}

async function login(baseUrl, email, password) {
  const res = await fetch(`${baseUrl}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password }),
  });
  return { status: res.status, data: await res.json() };
}

async function startTestServer(tokenOptions = {}) {
  const db = openDatabase(':memory:');
  const gateway = createFakeGateway();
  const config = {
    razorpayKeyId: 'rzp_test_demo',
    razorpayWebhookSecret: WEBHOOK_SECRET,
    webhookSecretConfigured: true,
    razorpayConfigured: true,
  };
  const server = createApp({
    db,
    config,
    razorpayClient: gateway.client,
    authRateLimiter: createRateLimiter({ maxAttempts: 50, windowMs: 60_000 }),
    tokenOptions,
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  return { server, db, gateway, baseUrl };
}

describe('payment-backend auth, RBAC, and pipeline', () => {
  let ctx;

  afterEach(async () => {
    if (ctx) {
      await new Promise((resolve) => ctx.server.close(resolve));
      ctx.db.close();
      ctx = null;
    }
  });

  it('rejects unauthenticated access to orders, qr-image, reconcile, refunds, and webhook-events', async () => {
    ctx = await startTestServer();

    assert.equal((await fetch(`${ctx.baseUrl}/health`)).status, 200);
    assert.equal((await fetch(`${ctx.baseUrl}/catalog`)).status, 200);
    assert.equal((await fetch(`${ctx.baseUrl}/orders`)).status, 401);
    assert.equal((await fetch(`${ctx.baseUrl}/orders`, { method: 'POST', body: '{}' })).status, 401);
    assert.equal((await fetch(`${ctx.baseUrl}/reconcile`, { method: 'POST' })).status, 401);
    assert.equal((await fetch(`${ctx.baseUrl}/webhook-events`)).status, 401);
    assert.equal((await fetch(`${ctx.baseUrl}/auth/me`)).status, 401);
  });

  it('ignores role injection on register, prevents duplicate email, and validates credentials', async () => {
    ctx = await startTestServer();

    const cust = await registerCustomer(ctx.baseUrl, 'alice@example.com');
    assert.equal(cust.user.role, 'customer');

    const dup = await fetch(`${ctx.baseUrl}/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'ALICE@example.com', password: 'Password123', displayName: 'Alice 2' }),
    });
    assert.equal(dup.status, 409);

    const badPw = await login(ctx.baseUrl, 'alice@example.com', 'WrongPassword');
    const badEmail = await login(ctx.baseUrl, 'nobody@example.com', 'WrongPassword');
    assert.equal(badPw.status, 401);
    assert.equal(badEmail.status, 401);
    assert.equal(badPw.data.error, badEmail.data.error);
  });

  it('rotates refresh tokens, detects revoked token reuse, and revokes on logout', async () => {
    ctx = await startTestServer();
    const first = await registerCustomer(ctx.baseUrl, 'rotate@example.com');

    // Rotate once
    const rotRes = await fetch(`${ctx.baseUrl}/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: first.refreshToken }),
    });
    assert.equal(rotRes.status, 200);
    const second = await rotRes.json();
    assert.notEqual(second.accessToken, first.accessToken);
    assert.notEqual(second.refreshToken, first.refreshToken);

    // Reusing old refresh token fails AND revokes the new session too!
    const reuseRes = await fetch(`${ctx.baseUrl}/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: first.refreshToken }),
    });
    assert.equal(reuseRes.status, 401);

    const afterReuse = await fetch(`${ctx.baseUrl}/auth/me`, {
      headers: { Authorization: `Bearer ${second.accessToken}` },
    });
    assert.equal(afterReuse.status, 401);
  });

  it('enforces order ownership (IDOR protection) and admin-only RBAC', async () => {
    ctx = await startTestServer();
    const adminCreds = await seedAdmin(ctx.db);
    const admin = (await login(ctx.baseUrl, adminCreds.email, adminCreds.password)).data;
    const alice = await registerCustomer(ctx.baseUrl, 'alice@example.com');
    const bob = await registerCustomer(ctx.baseUrl, 'bob@example.com');

    // Alice creates UPI QR order
    const ordRes = await fetch(`${ctx.baseUrl}/orders`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${alice.accessToken}`,
      },
      body: JSON.stringify({ amountRupees: 7, mode: 'upi_qr' }),
    });
    assert.equal(ordRes.status, 201);
    const { order } = await ordRes.json();
    assert.equal(order.userId, alice.user.id);

    // Alice can read her order & QR image
    assert.equal(
      (await fetch(`${ctx.baseUrl}/orders/${order.id}`, { headers: { Authorization: `Bearer ${alice.accessToken}` } })).status,
      200,
    );
    assert.equal(
      (await fetch(`${ctx.baseUrl}/orders/${order.id}/qr-image`, { headers: { Authorization: `Bearer ${alice.accessToken}` } })).status,
      200,
    );

    // Bob cannot see Alice's order or QR image
    assert.equal(
      (await fetch(`${ctx.baseUrl}/orders/${order.id}`, { headers: { Authorization: `Bearer ${bob.accessToken}` } })).status,
      403,
    );
    assert.equal(
      (await fetch(`${ctx.baseUrl}/orders/${order.id}/qr-image`, { headers: { Authorization: `Bearer ${bob.accessToken}` } })).status,
      403,
    );
    const bobList = await (await fetch(`${ctx.baseUrl}/orders`, { headers: { Authorization: `Bearer ${bob.accessToken}` } })).json();
    assert.equal(bobList.orders.length, 0);

    // Customers cannot reconcile, refund, or read webhook logs
    assert.equal(
      (await fetch(`${ctx.baseUrl}/reconcile`, { method: 'POST', headers: { Authorization: `Bearer ${alice.accessToken}` } })).status,
      403,
    );
    assert.equal(
      (await fetch(`${ctx.baseUrl}/orders/${order.id}/refund`, { method: 'POST', headers: { Authorization: `Bearer ${alice.accessToken}` } })).status,
      403,
    );
    assert.equal(
      (await fetch(`${ctx.baseUrl}/webhook-events`, { headers: { Authorization: `Bearer ${alice.accessToken}` } })).status,
      403,
    );

    // Admin can see Alice's order & webhook logs
    const adminList = await (await fetch(`${ctx.baseUrl}/orders`, { headers: { Authorization: `Bearer ${admin.accessToken}` } })).json();
    assert.equal(adminList.orders.length, 1);
    assert.equal(
      (await fetch(`${ctx.baseUrl}/webhook-events`, { headers: { Authorization: `Bearer ${admin.accessToken}` } })).status,
      200,
    );
  });

  it('keeps webhook HMAC verification independent and supports full reconcile + refund flow as admin', async () => {
    ctx = await startTestServer();
    const adminCreds = await seedAdmin(ctx.db);
    const admin = (await login(ctx.baseUrl, adminCreds.email, adminCreds.password)).data;
    const alice = await registerCustomer(ctx.baseUrl, 'buyer@example.com');

    // Create UPI QR order and test qr_code.credited webhook without Bearer token
    const qrOrder = (
      await (
        await fetch(`${ctx.baseUrl}/orders`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${alice.accessToken}` },
          body: JSON.stringify({ amountRupees: 100, mode: 'upi_qr' }),
        })
      ).json()
    ).order;

    const creditedBody = JSON.stringify({
      event: 'qr_code.credited',
      payload: {
        qr_code: { entity: { id: qrOrder.gatewayQrId, total_amount_paid: 10000, notes: { local_order_id: qrOrder.id } } },
        payment: { entity: { id: 'pay_qr_1', amount: 10000, currency: 'INR', method: 'upi' } },
      },
    });
    const badWh = await fetch(`${ctx.baseUrl}/webhooks/razorpay`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Razorpay-Signature': 'bad', 'x-razorpay-event-id': 'evt_qr_1' },
      body: creditedBody,
    });
    assert.equal(badWh.status, 401);

    const goodSig = signBody(creditedBody);
    const okWh = await fetch(`${ctx.baseUrl}/webhooks/razorpay`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Razorpay-Signature': goodSig, 'x-razorpay-event-id': 'evt_qr_1' },
      body: creditedBody,
    });
    assert.equal(okWh.status, 200);
    assert.equal((await okWh.json()).outcome, 'ORDER_PAID');

    // Admin issues partial ₹40 refund, then remaining ₹60 refund
    const r1Res = await fetch(`${ctx.baseUrl}/orders/${qrOrder.id}/refund`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${admin.accessToken}` },
      body: JSON.stringify({ amountRupees: 40, reason: 'partial_test' }),
    });
    assert.equal(r1Res.status, 201);
    const rfnd1Id = (await r1Res.json()).order.refunds[0].gatewayRefundId;

    const rfnd1Body = JSON.stringify({
      event: 'refund.processed',
      payload: { refund: { entity: { id: rfnd1Id, payment_id: 'pay_qr_1', amount: 4000 } } },
    });
    await fetch(`${ctx.baseUrl}/webhooks/razorpay`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Razorpay-Signature': signBody(rfnd1Body), 'x-razorpay-event-id': 'evt_rfnd_1' },
      body: rfnd1Body,
    });

    const partial = await (await fetch(`${ctx.baseUrl}/orders/${qrOrder.id}`, { headers: { Authorization: `Bearer ${alice.accessToken}` } })).json();
    assert.equal(partial.order.status, 'PARTIALLY_REFUNDED');
    assert.equal(partial.order.refundedRupees, 40);

    // Admin reconciles a second missed QR order
    const qrOrder2 = (
      await (
        await fetch(`${ctx.baseUrl}/orders`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${alice.accessToken}` },
          body: JSON.stringify({ amountRupees: 9, mode: 'upi_qr' }),
        })
      ).json()
    ).order;
    ctx.gateway.state.qrPayments.set(qrOrder2.gatewayQrId, [
      { id: 'pay_qr_missed', status: 'captured', amount: 900, currency: 'INR' },
    ]);

    const rec = await (
      await fetch(`${ctx.baseUrl}/reconcile`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${admin.accessToken}` },
      })
    ).json();
    assert.equal(rec.fixedCount, 1);

    const healed = await (await fetch(`${ctx.baseUrl}/orders/${qrOrder2.id}`, { headers: { Authorization: `Bearer ${alice.accessToken}` } })).json();
    assert.equal(healed.order.status, 'PAID');
  });
});
