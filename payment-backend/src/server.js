import { createApp } from './app.js';
import { loadConfig } from './config.js';
import { openDatabase } from './db.js';
import { createRazorpayClient } from './razorpayClient.js';

const config = loadConfig();
const db = openDatabase(config.dbPath);

const razorpayClient = config.razorpayConfigured
  ? createRazorpayClient({
      keyId: config.razorpayKeyId,
      keySecret: config.razorpayKeySecret,
    })
  : null;

const server = createApp({ db, config, razorpayClient });

server.listen(config.port, config.host, () => {
  console.log(`payment-backend listening on http://localhost:${config.port}`);
  console.log(`Database: ${config.dbPath}`);
  console.log(`Razorpay API keys: ${config.razorpayConfigured ? 'CONFIGURED' : 'NOT SET (update .env)'}`);
  console.log(`Webhook secret: ${config.webhookSecretConfigured ? 'CONFIGURED' : 'NOT SET (update .env)'}`);
});

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    server.close(() => {
      db.close();
      process.exit(0);
    });
  });
}
