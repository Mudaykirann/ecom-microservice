# Order and Inventory Idempotency

This guide explains how the Order and Inventory services handle retries for
order creation, adding an order item, and reserving stock.

## The core idea

An idempotency key identifies one logical operation. If the client retries that
same operation because the response was lost or delayed, it sends the same key
and the same request again. The service replays the saved result instead of
performing the operation twice.

```text
Same operation + same key + same request  -> replay the original result
Same key + different request              -> reject with a conflict
New operation + new key                   -> perform a new operation
```

The key does not generate an order ID or item ID. The database generates those
IDs. The idempotency record maps a key to the original response, including the
generated ID.

## Creating an order

Endpoint:

```http
POST /api/v1/orders
Idempotency-Key: <unique key>
```

The Order service records the key under operation type `CREATE_ORDER`. The first
successful request creates a pending order and saves its response. Repeating
the request with the same key returns that saved response and therefore the
same order ID.

```mermaid
sequenceDiagram
    actor Client
    participant Order as Order service
    participant DB as Order database

    Client->>Order: POST /orders, key K
    Order->>DB: Claim (K, CREATE_ORDER)
    DB-->>Order: Key is new
    Order->>DB: Create order and save response with generated ID
    DB-->>Order: Commit
    Order-->>Client: 201 Created, order ID 101

    Client->>Order: Retry POST /orders, key K
    Order->>DB: Find (K, CREATE_ORDER)
    DB-->>Order: Completed record, response contains order ID 101
    Order-->>Client: Replay 201 response, order ID 101
```

Using a different key means the client is asking to create a different order,
so a new order ID is expected.

## Adding order items and reserving stock

Endpoint:

```http
POST /api/v1/orders/{orderId}/items
Idempotency-Key: <unique key for this add-item operation>
Content-Type: application/json

{
  "productId": 5,
  "quantity": 1
}
```

The Order service hashes the meaningful request values: `orderId`,
`productId`, and `quantity`.

- Same key and same values: replay the same order-item response and item ID.
- Same key but different values: reject with `409 Conflict`.
- Adding another item: send a new key, even if it is for the same product.

After creating the order item, Order calls Inventory to reserve its quantity.
It derives a downstream Inventory key from the order ID and the add-item key.
Inventory stores that key, reservation details, and the original successful
response with the reservation. An exact retry returns the saved response
without increasing reserved stock again.

```mermaid
sequenceDiagram
    actor Client
    participant Order as Order service
    participant OrderDB as Order database
    participant Inventory as Inventory service
    participant InventoryDB as Inventory database

    Client->>Order: POST /orders/101/items, key ITEM-A, product 5, qty 1
    Order->>OrderDB: Claim (ITEM-A, ADD_ITEM) with request hash
    OrderDB-->>Order: Key is new
    Order->>OrderDB: Create item 201 and update order total
    OrderDB-->>Order: Item 201 saved
    Order->>Inventory: Reserve product 5 for order 101 / item 201<br/>derived key order-101-item-ITEM-A
    Inventory->>InventoryDB: Atomically increase reserved quantity if stock allows
    Inventory->>InventoryDB: Save reservation, key, and original response
    InventoryDB-->>Inventory: Commit
    Inventory-->>Order: 200 OK, reservation result
    Order->>OrderDB: Save completed ITEM-A response with item ID 201
    OrderDB-->>Order: Commit
    Order-->>Client: 201 Created, item ID 201

    Client->>Order: Retry same add-item request with key ITEM-A
    Order->>OrderDB: Find (ITEM-A, ADD_ITEM)
    OrderDB-->>Order: Completed response for item 201
    Order-->>Client: Replay item ID 201; no new reservation
```

### Adding a second item

Each distinct item-add action needs its own key:

```text
Item 1: key ITEM-A, product 5, quantity 1 -> item ID 201
Retry 1: key ITEM-A, same product and quantity -> replay item ID 201

Item 2: key ITEM-B, product 8, quantity 2 -> a different item ID
Retry 2: key ITEM-B, same product and quantity -> replay that item ID
```

If both items are for the same product, `ITEM-A` and `ITEM-B` still represent
two separate add-item operations and therefore create two separate item
records and reservations. Reusing `ITEM-A` for item 2 asks the service to
replay item 1; it is not a request to add a second item.

## Completing or failing an order

Adding an item reserves stock; it does not deduct stock yet.

```mermaid
flowchart TD
    A[Order has pending reservations] --> B{Requested new status}
    B -->|COMPLETED| C[Commit each reservation]
    B -->|FAILED| D[Release each reservation]
    C --> E[Decrease stock and reserved quantity once]
    D --> F[Decrease reserved quantity once]
    E --> G[Save order status COMPLETED]
    F --> H[Save order status FAILED]
    E --> I[Repeated Inventory commit is a no-op]
    F --> J[Repeated Inventory release is a no-op]
```

For example, with stock `20`:

| Point in the flow | Stock | Reserved | Available |
|---|---:|---:|---:|
| Before adding items | 20 | 0 | 20 |
| After reserving two units | 20 | 2 | 18 |
| After completing the order | 18 | 0 | 18 |
| After failing an order with two reserved units | 20 | 0 | 20 |

Inventory commit and release use the stable `(orderId, orderItemId)` reservation
identity and lifecycle state. They do not use the add-item idempotency key.

## Expected responses

| Request case | Expected behavior |
|---|---|
| First successful order creation | `201 Created`; response contains generated order ID |
| Replay order creation with same key | Replayed `201` response and same order ID |
| First successful add-item request | `201 Created`; response contains generated item ID |
| Replay add-item with same key and same request | Replayed response and same item ID |
| Reuse an Order key with different request values | `409 Conflict` |
| Replay an Inventory reservation with same key and same details | `200 OK`; saved reservation response, no second stock change |
| Reuse an Inventory key with different reservation details | `409 Conflict` |
| Reservation exceeds available stock | `409 Conflict`; stock is not oversold |
| Key is missing on a required endpoint | `400 Bad Request` from required-header validation |

If two matching requests arrive concurrently, the database uniqueness rules
allow only one to claim the key. A request that encounters a completed key
replays its result; a request that sees an in-progress operation may receive
`425 Too Early` and can retry later with the same key.

The Order service claims a key with PostgreSQL `INSERT ... ON CONFLICT DO
NOTHING`. It must not use JPA `save` for the initial claim: because the
composite ID is assigned, Spring Data can treat the entity as existing and
merge it, overwriting the completed record instead of preserving it for replay.

## REST Client example

Use fresh UUIDs for a fresh test run. Keep each key unchanged when retrying that
same operation.

```http
@createOrderKey = b0c2e0d1-4572-4c0f-a0d4-0f92593cb7e1
@firstItemKey = 4ba671fd-a7b6-46ce-a96e-3304a38575af
@secondItemKey = 96ca9c96-7518-43b6-80df-1166304da9ed

# Create an order. Capture its id from this response.
POST http://localhost:8080/api/v1/orders
Idempotency-Key: {{createOrderKey}}

###
# Replay the same create operation. Expect the same order id.
POST http://localhost:8080/api/v1/orders
Idempotency-Key: {{createOrderKey}}

###
# Add the first item.
POST http://localhost:8080/api/v1/orders/{{orderId}}/items
Idempotency-Key: {{firstItemKey}}
Content-Type: application/json

{
  "productId": {{productId}},
  "quantity": 1
}

###
# Replay the first item operation exactly. Expect the same item id.
POST http://localhost:8080/api/v1/orders/{{orderId}}/items
Idempotency-Key: {{firstItemKey}}
Content-Type: application/json

{
  "productId": {{productId}},
  "quantity": 1
}

###
# Add a second item operation. Use a new key.
POST http://localhost:8080/api/v1/orders/{{orderId}}/items
Idempotency-Key: {{secondItemKey}}
Content-Type: application/json

{
  "productId": {{productId}},
  "quantity": 1
}
```

The second item request may use the same product and quantity; the new key
means it is a distinct operation. With stock `20`, after the first add-item
operation and its replay, reserved quantity should still be `1`. After the
second distinct add-item operation, reserved quantity should be `2`.

The current full REST Client examples are in [`test.http`](../test.http).

## Important implementation boundary

Order and Inventory have separate databases and cannot share one local database
transaction. The normal successful path records the Order item, reserves stock
in Inventory, and stores the completed Order idempotency response. If a
downstream response is lost after Inventory commits its reservation, Order
must preserve enough information to retry that same reservation with the same
order-item identity. Removing the Order item and idempotency record in that
uncertain-failure case can make a later retry use a different item ID. This is
a distributed recovery case and is not solved merely by storing keys in both
services.

The combined `POST /api/v1/orders/place/{productId}` operation also composes
creation, item addition, and completion. Do not treat it as a verified
successful-replay flow until its already-completed-order retry behavior is
handled.

## Order history and pending item changes

The Order service can return a paginated order list, optionally filtered by
status:

```http
GET /api/v1/orders?page=0&size=20&status=PENDING
```

`status` is optional and accepts `PENDING`, `COMPLETED`, or `FAILED`. Page
numbers start at zero, and page sizes are limited to 100. Each result includes
the order's items and totals, so the client does not need to fetch each order
separately.

While an order is `PENDING`, the client can change an item's quantity:

```http
PUT /api/v1/orders/{orderId}/items/{itemId}
Idempotency-Key: <unique key for this quantity change>
Content-Type: application/json

{
  "quantity": 3
}
```

Increasing quantity atomically reserves only the additional units; if stock is
insufficient, the request conflicts and the order quantity stays unchanged.
Decreasing quantity releases the difference. The order total is recalculated
using the item's original `priceAtPurchase`. A repeated request with the same
key and payload replays its result.

To remove an item from a pending order:

```http
DELETE /api/v1/orders/{orderId}/items/{itemId}
Idempotency-Key: <unique key for this removal>
```

The Order service first releases the item's reservation through Inventory,
then removes the item and recalculates the total. The response is the updated
order. Use the same key when retrying that removal. A non-pending order cannot
be edited or have items removed.

## Inventory reservation history

The Inventory service returns a paginated view of reservation records without
exposing idempotency keys or saved response bodies:

```http
GET /inventory/reservations?page=0&size=20&orderId=101&state=RESERVED
```

Optional filters are `orderId`, `productId`, and `state` (`RESERVED`,
`COMMITTED`, or `RELEASED`). The response contains reservation ID, order and
item IDs, product ID, quantity, lifecycle state, and creation time. This is a
view of reservation records and their current lifecycle state; it is not an
audit log of every quantity adjustment.

Inventory's internal quantity-adjustment endpoint is:

```http
PUT /api/inventory/reservations/{orderId}/{orderItemId}
Idempotency-Key: <Order-generated operation key>
Content-Type: application/json

{
  "quantity": 3
}
```

Order calls this endpoint while processing the Order item update. The
Inventory service persists its operation result and rejects a conflicting
reuse of the same key. Clients should edit items through the Order endpoint
instead of calling this Inventory endpoint directly.
