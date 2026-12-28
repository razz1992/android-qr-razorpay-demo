# payment-backend

Lightweight, zero-dependency Node.js 24 backend for testing the full Razorpay **Test Mode** pipeline:

**Order → Payment Link (QR-ready URL) → HMAC-SHA256 Webhook → Reconciliation → Partial / Full Refund**

## Catalog
- `chai_pack` — Masala Chai Pack (`₹49`)
- `notebook` — Pocket Notebook (`₹99`)
- `coffee_mug` — Ceramic Coffee Mug (`₹149`)
- Random Test Order — `₹1`–`₹200` (`POST /orders` with `{ "random": true }`)

## Quick setup

1. **Add your Razorpay Test Mode keys** in `.env` (already created with a freshly generated `RAZORPAY_WEBHOOK_SECRET`):
   - `RAZORPAY_KEY_ID=rzp_test_...`
   - `RAZORPAY_KEY_SECRET=...`
   - Never commit `.env` or paste secrets into chat or the Android app.

2. **Create your Admin account** (required for browser console, Reconcile, Refunds, and Webhook logs):
   ```powershell
   npm run seed-admin
   ```

3. **Run automated pipeline & auth tests:**
   ```powershell
   npm test
   ```

4. **Start the server:**
   ```powershell
   npm start
   ```
   Open `http://localhost:9968` in your browser and sign in with your admin account.

5. **Start the Cloudflare Quick Tunnel** (in a second terminal — free, no signup):
   ```powershell
   cloudflared tunnel --url http://localhost:9968
   ```
   Copy the printed `https://....trycloudflare.com` URL.

6. **Configure the Webhook in Razorpay Dashboard (Test Mode):**
   - Go to **Settings → Webhooks → Add New Webhook**
   - **Webhook URL:** `https://<your-tunnel-url>/webhooks/razorpay`
   - **Secret:** copy `RAZORPAY_WEBHOOK_SECRET` from `.env`
   - **Active Events:**
     - `qr_code.credited`
     - `qr_code.closed`
     - `payment_link.paid`
     - `payment.captured`
     - `payment.failed`
     - `refund.created`
     - `refund.processed`
     - `refund.failed`

## API Endpoints
- `GET /health`
- `GET /catalog`
- `POST /orders` (`{ itemId, mode? }`, `{ random: true, mode? }`, or `{ amountRupees: 1..200, mode? }` — `mode` defaults to `"upi_qr"`, also supports `"payment_link"`)
- `GET /orders`, `GET /orders/:id`, and `GET /orders/:id/qr-image` (proxies Razorpay hosted UPI QR image)
- `POST /webhooks/razorpay` (raw-body HMAC-SHA256 + `x-razorpay-event-id` idempotency)
- `POST /reconcile` (`?all=true` to check already-settled orders too)
- `POST /orders/:id/refund` (`{ amountRupees?, reason? }`)
- `GET /webhook-events` & `GET /reconciliation-runs`
