import crypto from 'node:crypto';

const RAZORPAY_API_BASE = 'https://api.razorpay.com/v1';

export function verifyWebhookSignature(rawBody, signatureHeader, webhookSecret) {
  if (!webhookSecret || !signatureHeader || typeof signatureHeader !== 'string') {
    return false;
  }

  const expectedHex = crypto
    .createHmac('sha256', webhookSecret)
    .update(rawBody)
    .digest('hex');

  const expectedBuf = Buffer.from(expectedHex, 'utf8');
  const receivedBuf = Buffer.from(signatureHeader.trim().toLowerCase(), 'utf8');

  if (expectedBuf.length !== receivedBuf.length) {
    return false;
  }
  return crypto.timingSafeEqual(expectedBuf, receivedBuf);
}

export function createRazorpayClient({ keyId, keySecret, fetchImpl = fetch }) {
  const authHeader = 'Basic ' + Buffer.from(`${keyId}:${keySecret}`).toString('base64');

  async function request(method, path, body) {
    const response = await fetchImpl(`${RAZORPAY_API_BASE}${path}`, {
      method,
      headers: {
        Authorization: authHeader,
        'Content-Type': 'application/json',
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });

    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = { raw: text };
    }

    if (!response.ok) {
      const description = data?.error?.description || `Razorpay API error (${response.status})`;
      const err = new Error(description);
      err.statusCode = response.status;
      err.details = data;
      throw err;
    }

    return data;
  }

  return {
    createPaymentLink({ orderId, amountPaise, description, currency = 'INR' }) {
      return request('POST', '/payment_links', {
        amount: amountPaise,
        currency,
        reference_id: orderId,
        description,
        notify: { sms: false, email: false },
        reminder_enable: false,
        notes: { local_order_id: orderId },
      });
    },

    createQrCode({ orderId, name, amountPaise, description, closeByUnix }) {
      const payload = {
        type: 'upi_qr',
        name: String(name || 'MyFirstApp Store').slice(0, 50),
        usage: 'single_use',
        fixed_amount: true,
        payment_amount: amountPaise,
        description: String(description || orderId).slice(0, 200),
        close_by: closeByUnix ?? Math.floor(Date.now() / 1000) + 1800,
        notes: { local_order_id: orderId },
      };
      return request('POST', '/payments/qr_codes', payload);
    },

    fetchQrCode(qrId) {
      return request('GET', `/payments/qr_codes/${encodeURIComponent(qrId)}`);
    },

    fetchQrPayments(qrId) {
      return request('GET', `/payments/qr_codes/${encodeURIComponent(qrId)}/payments`);
    },

    async fetchImage(imageUrl) {
      const response = await fetchImpl(imageUrl, {
        method: 'GET',
        headers: { Authorization: authHeader },
      });
      if (!response.ok) {
        const err = new Error(`Failed to fetch QR image (${response.status})`);
        err.statusCode = response.status;
        throw err;
      }
      const contentType = response.headers.get('content-type') || 'image/png';
      const arrayBuffer = await response.arrayBuffer();
      return { contentType, buffer: Buffer.from(arrayBuffer) };
    },

    fetchPaymentLink(linkId) {
      return request('GET', `/payment_links/${encodeURIComponent(linkId)}`);
    },

    fetchPayment(paymentId) {
      return request('GET', `/payments/${encodeURIComponent(paymentId)}`);
    },

    createRefund({ paymentId, amountPaise, notes = {} }) {
      return request('POST', `/payments/${encodeURIComponent(paymentId)}/refund`, {
        amount: amountPaise,
        speed: 'normal',
        notes,
      });
    },

    fetchRefund(paymentId, refundId) {
      return request(
        'GET',
        `/payments/${encodeURIComponent(paymentId)}/refunds/${encodeURIComponent(refundId)}`,
      );
    },
  };
}
