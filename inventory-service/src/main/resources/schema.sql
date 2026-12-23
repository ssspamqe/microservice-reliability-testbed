CREATE TABLE IF NOT EXISTS stock (
    sku varchar(32) PRIMARY KEY,
    available integer NOT NULL CHECK (available >= 0)
);

CREATE TABLE IF NOT EXISTS reservations (
    order_id uuid PRIMARY KEY,
    sku varchar(32) NOT NULL,
    quantity integer NOT NULL CHECK (quantity > 0)
);

INSERT INTO stock (sku, available) VALUES ('SKU-1', 10000)
ON CONFLICT (sku) DO NOTHING;
