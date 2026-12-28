import path from 'node:path';

function isConfiguredValue(value) {
  return Boolean(value && !value.includes('REPLACE_'));
}

export function loadConfig(env = process.env) {
  const keyId = (env.RAZORPAY_KEY_ID ?? '').trim();
  const keySecret = (env.RAZORPAY_KEY_SECRET ?? '').trim();
  const webhookSecret = (env.RAZORPAY_WEBHOOK_SECRET ?? '').trim();

  return {
    port: Number(env.PORT || 9968),
    host: env.HOST || '0.0.0.0',
    dbPath: path.resolve(env.DB_PATH || './data/payments.db'),
    razorpayKeyId: keyId,
    razorpayKeySecret: keySecret,
    razorpayWebhookSecret: webhookSecret,
    razorpayConfigured: isConfiguredValue(keyId) && isConfiguredValue(keySecret),
    webhookSecretConfigured: isConfiguredValue(webhookSecret),
  };
}
