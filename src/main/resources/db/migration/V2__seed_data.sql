-- Demo seed data for local evaluation. Do not use in production.
INSERT INTO customers (full_name, email) VALUES
    ('Budi Santoso', 'budi@example.test'),
    ('Siti Rahayu', 'siti@example.test'),
    ('Andi Wijaya', 'andi@example.test');

INSERT INTO accounts (customer_id, account_number, currency, balance, status) VALUES
    ((SELECT id FROM customers WHERE email = 'budi@example.test'), '1000000001', 'IDR', 5000000.00, 'ACTIVE'),
    ((SELECT id FROM customers WHERE email = 'siti@example.test'), '1000000002', 'IDR', 2500000.00, 'ACTIVE'),
    ((SELECT id FROM customers WHERE email = 'andi@example.test'), '1000000003', 'IDR', 1000000.00, 'ACTIVE'),
    ((SELECT id FROM customers WHERE email = 'andi@example.test'), '1000000004', 'IDR', 500000.00, 'FROZEN');
