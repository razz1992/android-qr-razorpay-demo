export const CATALOG = [
  {
    id: 'chai_pack',
    name: 'Masala Chai Pack',
    description: 'Freshly blended small-batch tea (100g)',
    amountRupees: 49,
    amountPaise: 4900,
    currency: 'INR',
  },
  {
    id: 'notebook',
    name: 'Pocket Notebook',
    description: 'A6 ruled craft notebook (80 pages)',
    amountRupees: 99,
    amountPaise: 9900,
    currency: 'INR',
  },
  {
    id: 'coffee_mug',
    name: 'Ceramic Coffee Mug',
    description: 'Matte finish stoneware mug (300ml)',
    amountRupees: 149,
    amountPaise: 14900,
    currency: 'INR',
  },
];

export function findCatalogItem(itemId) {
  return CATALOG.find((item) => item.id === itemId) ?? null;
}

export function createRandomTestItem(randomFn = Math.random) {
  const amountRupees = Math.floor(randomFn() * 200) + 1;
  return {
    id: 'random_test',
    name: `Random Test Order (₹${amountRupees})`,
    description: 'Variable amount test order between ₹1 and ₹200',
    amountRupees,
    amountPaise: amountRupees * 100,
    currency: 'INR',
  };
}
