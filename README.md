# fund-transfer-service

RESTful API layanan transfer dana antar-nasabah dengan Spring Boot 3.5, Java 21, dan PostgreSQL 17.

Satu endpoint bisnis: `POST /api/v1/transfers`.

## Fitur

- Transfer atomik: debit, kredit, pencatatan transfer, dan ledger dalam satu transaksi database.
- Concurrency management: row lock berurutan (`ORDER BY id ... FOR UPDATE`) mencegah deadlock dan saldo minus.
- Duplicate request protection: header `Idempotency-Key`, hash payload SHA-256, replay mengembalikan hasil lama.
- Rate limiting per API key dengan token bucket (Bucket4j + Caffeine), header `Retry-After`.
- Autentikasi API key constant-time.
- Exception handling seragam: RFC 9457 Problem Details + `code` + `traceId`.
- Unit test dan integration test dengan Testcontainers PostgreSQL.
- Dokumentasi OpenAPI otomatis (springdoc + Swagger UI).
- Docker multi-stage dan Docker Compose (PostgreSQL + aplikasi).

## Arsitektur

```
Client
  |
  v
TraceIdFilter           X-Trace-Id server-generated, masuk MDC log
  |
ApiKeyAuthFilter        X-API-Key -> apiKeyId ("key-N"), constant-time compare
  |
RateLimitFilter         token bucket per apiKeyId, X-RateLimit-*, 429 + Retry-After
  |
TransferController      POST /api/v1/transfers, validasi bean validation
  |
TransferService         validasi Idempotency-Key, cek mata uang, hash payload
  |
TransferRepository      panggil SELECT ... FROM fn_transfer_funds(...)
  |
PostgreSQL              advisory lock, row lock, cek aturan, update saldo, insert transfer + ledger
```

| Package | Isi | Tanggung jawab |
|---|---|---|
| `config` | `ApiKeyProperties`, `RateLimitProperties` | binding konfigurasi environment |
| `controller` | `TransferController` | endpoint HTTP, validasi bean validation |
| `service` | `TransferService`, `TransferResult`, `RequestHasher`, `TokenBucketRateLimiter` | aturan bisnis, idempotency, rate limiter |
| `repository` | `TransferRepository` | panggil `fn_transfer_funds` |
| `entity` | `Transfer` | representasi baris tabel `transfers` |
| `dto` | `TransferRequest`, `TransferResponse`, `ErrorResponse`, `FieldValidationError` | kontrak request/response |
| `exception` | `ApiErrorCode`, `ApiException`, `GlobalExceptionHandler`, `SqlErrorTranslator` | error domain, pemetaan SQLSTATE, response RFC 9457 |
| `filter` | `TraceIdFilter`, `ApiKeyAuthFilter`, `RateLimitFilter` | trace id, autentikasi, rate limiting |
| `db/migration` | `V1__init_schema.sql`, `V2__seed_data.sql` | Flyway: tabel, function, data awal |

Struktur package:

```text
com.alimkinpark.transfer/
├── FundTransferServiceApplication.java
├── config/
├── controller/
├── service/
├── repository/
├── entity/
├── dto/
├── exception/
└── filter/
```

### Kenapa JDBC + function database

Semua langkah kritis transfer ada di satu function PL/pgSQL. Aplikasi memanggilnya dengan satu statement, jadi tidak ada celah antara cek saldo dan update saldo. Spring hanya menerjemahkan error SQLSTATE menjadi response HTTP.

### Concurrency management

1. `pg_advisory_xact_lock(hashtextextended(api_key_id || ':' || idempotency_key, 0))` menyerialkan request dengan key sama. Request kedua menunggu lalu melihat transfer pertama dan mengembalikan replay.
2. Dua akun dikunci dengan `SELECT ... FOR UPDATE` dalam urutan `id` naik, sehingga transfer A-ke-B dan B-ke-A tidak saling menunggu (tanpa deadlock).
3. `CHECK (balance >= 0)` di tabel `accounts` menjadi pengaman terakhir.
4. `UNIQUE (api_key_id, idempotency_key)` menjadi pengaman terakhir untuk duplikasi.

### Idempotency

- `Idempotency-Key` wajib, format `^[A-Za-z0-9_-]{8,64}$`, berlaku per API key. Dua klien berbeda boleh memakai key yang sama.
- Payload dinormalisasi sebelum di-hash: skala nominal disamakan (`150000` = `150000.00`), deskripsi di-trim, null/blank dianggap sama.
- Key sama + payload sama: `200 OK`, body sama, header `Idempotent-Replayed: true`, tanpa mutasi saldo kedua.
- Key sama + payload beda: `409 IDEMPOTENCY_KEY_REUSED`, tanpa mutasi.
- Request yang gagal (validasi, saldo kurang, akun tidak ada) tidak menyimpan key, sehingga key bisa dipakai ulang.

### Rate limiting

- Token bucket per API key. Default: kapasitas 10, isi ulang penuh tiap 1 menit (greedy, 1 token per 6 detik).
- Konfigurasi: `RATE_LIMIT_CAPACITY`, `RATE_LIMIT_PERIOD` (format ISO-8601, misal `PT1M`), `RATE_LIMIT_MAX_BUCKETS`.
- Respons sukses dan error memuat `X-RateLimit-Limit` dan `X-RateLimit-Remaining`. Penolakan: `429` + `Retry-After` (detik).
- State limiter ada di memori per instance. Untuk multi-instance, ganti backend ke Redis (Bucket4j Redis) atau rate limit di API gateway. Kunci bucket adalah `key-N` (indeks API key), bukan secret.

## Struktur tabel

Script: [`src/main/resources/db/migration/V1__init_schema.sql`](src/main/resources/db/migration/V1__init_schema.sql), data awal: [`V2__seed_data.sql`](src/main/resources/db/migration/V2__seed_data.sql). Flyway menjalankan keduanya otomatis saat aplikasi start.

### `customers`

| Kolom | Tipe | Keterangan |
|---|---|---|
| `id` | `BIGINT` identity PK | |
| `full_name` | `VARCHAR(120)` NOT NULL | |
| `email` | `VARCHAR(160)` NOT NULL UNIQUE | |
| `created_at` | `TIMESTAMPTZ` NOT NULL | default `now()` |

### `accounts`

| Kolom | Tipe | Keterangan |
|---|---|---|
| `id` | `BIGINT` identity PK | |
| `customer_id` | `BIGINT` NOT NULL FK -> `customers(id)` | |
| `account_number` | `VARCHAR(10)` NOT NULL UNIQUE | |
| `currency` | `CHAR(3)` NOT NULL | |
| `balance` | `NUMERIC(19,2)` NOT NULL | `CHECK (balance >= 0)` |
| `status` | `VARCHAR(16)` NOT NULL | `ACTIVE`, `FROZEN`, `CLOSED` |
| `created_at`, `updated_at` | `TIMESTAMPTZ` NOT NULL | |

### `transfers`

| Kolom | Tipe | Keterangan |
|---|---|---|
| `id` | `BIGINT` identity PK | |
| `reference_number` | `VARCHAR(32)` NOT NULL UNIQUE | format `TRF-YYYYMMDD-<12 hex>` |
| `idempotency_key` | `VARCHAR(64)` NOT NULL | unik per `api_key_id` |
| `request_hash` | `CHAR(64)` NOT NULL | SHA-256 payload ternormalisasi |
| `api_key_id` | `VARCHAR(64)` NOT NULL | `key-N`, bukan secret |
| `sender_account_id`, `recipient_account_id` | `BIGINT` NOT NULL FK -> `accounts(id)` | `CHECK` akun berbeda |
| `sender_account_number`, `recipient_account_number` | `VARCHAR(10)` NOT NULL | snapshot |
| `amount` | `NUMERIC(19,2)` NOT NULL | `CHECK (amount > 0)` |
| `currency` | `CHAR(3)` NOT NULL | |
| `description` | `VARCHAR(140)` | |
| `status` | `VARCHAR(16)` NOT NULL | `COMPLETED` |
| `created_at` | `TIMESTAMPTZ` NOT NULL | |
| Constraint | | `UNIQUE (api_key_id, idempotency_key)` |

### `account_mutations`

Ledger per sisi transfer: satu baris `DEBIT` untuk pengirim, satu baris `CREDIT` untuk penerima.

| Kolom | Tipe | Keterangan |
|---|---|---|
| `id` | `BIGINT` identity PK | |
| `transfer_id` | `BIGINT` NOT NULL FK -> `transfers(id)` | |
| `account_id` | `BIGINT` NOT NULL FK -> `accounts(id)` | |
| `entry_type` | `VARCHAR(8)` NOT NULL | `DEBIT` atau `CREDIT` |
| `amount` | `NUMERIC(19,2)` NOT NULL | `CHECK (amount > 0)` |
| `balance_after` | `NUMERIC(19,2)` NOT NULL | saldo akun setelah mutasi |
| `created_at` | `TIMESTAMPTZ` NOT NULL | |

### Function `fn_transfer_funds`

Parameter: `p_api_key_id`, `p_idempotency_key`, `p_request_hash`, `p_sender_number`, `p_recipient_number`, `p_amount`, `p_currency`, `p_description`.

Mengembalikan satu baris dengan `outcome` `CREATED` atau `REPLAYED` beserta data transfer. Langkah:

1. Advisory lock per `(api_key_id, idempotency_key)`.
2. Jika key sudah ada: hash sama -> `REPLAYED`, hash beda -> `RAISE ERRCODE 'RM409'`.
3. Tolak akun sama (`RM422 SAME_ACCOUNT`).
4. Lock kedua akun berurutan `id`.
5. Cek akun ada (`RM404`), status `ACTIVE`, mata uang cocok, saldo cukup (`RM422`).
6. Update kedua saldo, insert `transfers`, insert dua `account_mutations`.
7. Kembalikan `CREATED`.

## Kontrak API

### `POST /api/v1/transfers`

Header:

| Header | Wajib | Keterangan |
|---|---|---|
| `Content-Type` | ya | `application/json` |
| `X-API-Key` | ya | API key klien |
| `Idempotency-Key` | ya | `^[A-Za-z0-9_-]{8,64}$`, unik per API key |

Body:

```json
{
  "senderAccountNumber": "1000000001",
  "recipientAccountNumber": "1000000002",
  "amount": 150000.00,
  "currency": "IDR",
  "description": "Bayar kontrakan"
}
```

Validasi: nomor akun tepat 10 digit, `amount` minimal `0.01` dengan maksimal 2 desimal, `currency` 3 huruf besar (saat ini hanya `IDR`), `description` maksimal 140 karakter. Field asing ditolak.

Respons sukses `201 Created` (atau `200 OK` untuk replay dengan header `Idempotent-Replayed: true`):

```json
{
  "transferId": 1,
  "referenceNumber": "TRF-20261230-9D3EC37F64D0",
  "senderAccountNumber": "1000000001",
  "recipientAccountNumber": "1000000002",
  "amount": 150000.00,
  "currency": "IDR",
  "description": "Bayar kontrakan",
  "status": "COMPLETED",
  "createdAt": "2026-12-30T07:33:43.612848Z"
}
```

Error (RFC 9457):

```json
{
  "type": "urn:problem:fund-transfer:insufficient-funds",
  "title": "Unprocessable Entity",
  "status": 422,
  "code": "INSUFFICIENT_FUNDS",
  "detail": "Insufficient balance in sender account",
  "traceId": "fe50c8f4-3f5e-4799-9ff1-55005d258a30",
  "timestamp": "2026-12-30T07:33:43.687018Z"
}
```

| Status | `code` | Kapan |
|---|---|---|
| 400 | `VALIDATION_FAILED` | field tidak valid, header hilang, `Idempotency-Key` format salah |
| 400 | `MALFORMED_REQUEST` | JSON rusak atau field asing |
| 401 | `UNAUTHORIZED` | `X-API-Key` hilang/salah |
| 404 | `ACCOUNT_NOT_FOUND` | akun pengirim/penerima tidak ada |
| 405 | `METHOD_NOT_ALLOWED` | method selain POST |
| 409 | `IDEMPOTENCY_KEY_REUSED` | key sama, payload beda |
| 409 | `CONCURRENT_MODIFICATION` | serialization failure/deadlock database |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` bukan JSON |
| 422 | `SAME_ACCOUNT` | pengirim = penerima |
| 422 | `ACCOUNT_NOT_ACTIVE` | akun tidak `ACTIVE` |
| 422 | `CURRENCY_NOT_SUPPORTED` | mata uang tidak didukung |
| 422 | `INSUFFICIENT_FUNDS` | saldo pengirim kurang |
| 429 | `RATE_LIMIT_EXCEEDED` | kuota habis, ada `Retry-After` |
| 500 | `INTERNAL_ERROR` | error tak terduga, detail tidak dibocorkan |

Dokumentasi OpenAPI dihasilkan otomatis oleh springdoc dari anotasi controller dan DTO:

- Swagger UI: http://localhost:8080/swagger-ui.html
- Dokumen OpenAPI: http://localhost:8080/v3/api-docs (JSON, OpenAPI 3.1)

Endpoint dokumentasi tidak butuh API key. Koleksi Postman: [`postman/fund-transfer-service.postman_collection.json`](postman/fund-transfer-service.postman_collection.json).

## Menjalankan dengan Docker Compose

Butuh Docker Desktop/Engine dengan Compose v2.

```bash
docker compose up --build -d
docker compose ps
curl -s http://localhost:8080/actuator/health
```

Compose menjalankan:

- `db`: `postgres:17-alpine`, port `5432`, volume `postgres_data`, healthcheck `pg_isready`.
- `app`: image hasil `Dockerfile` multi-stage (Maven build, JRE 21 Alpine, user non-root `app`), port `8080`, menunggu `db` sehat, Flyway migrasi otomatis.

Konfigurasi lewat `.env` (contoh di `.env.example`):

| Variabel | Default | Keterangan |
|---|---|---|
| `POSTGRES_DB` | `fund_transfer` | nama database |
| `POSTGRES_USER` | `fund_transfer` | user database |
| `POSTGRES_PASSWORD` | `fund_transfer` | password database |
| `POSTGRES_PORT` | `5432` | port host database |
| `SERVER_PORT` | `8080` | port host aplikasi |
| `API_KEYS` | `demo-api-key-change-me` | daftar API key dipisah koma |
| `RATE_LIMIT_CAPACITY` | `10` | token per bucket |
| `RATE_LIMIT_PERIOD` | `PT1M` | periode isi ulang penuh |

Catatan: default di atas hanya untuk evaluasi lokal. Ganti `API_KEYS` dan password database untuk pemakaian nyata.

### Contoh `curl`

```bash
curl -i -X POST http://localhost:8080/api/v1/transfers \
  -H 'Content-Type: application/json' \
  -H 'X-API-Key: demo-api-key-change-me' \
  -H 'Idempotency-Key: transfer-key-00000001' \
  -d '{
    "senderAccountNumber": "1000000001",
    "recipientAccountNumber": "1000000002",
    "amount": 150000.00,
    "currency": "IDR",
    "description": "Bayar kontrakan"
  }'
```

Kirim ulang perintah yang sama: respons `200` dengan `Idempotent-Replayed: true` dan `transferId` sama.

Ubah `amount` dengan key yang sama: `409 IDEMPOTENCY_KEY_REUSED`.

### Data awal

| Akun | Pemilik | Saldo | Status |
|---|---|---|---|
| `1000000001` | Mohamad Nuralim | 5.000.000,00 IDR | ACTIVE |
| `1000000002` | Aprilia Melinda Sari | 2.500.000,00 IDR | ACTIVE |
| `1000000003` | Azriansyah Danko | 1.000.000,00 IDR | ACTIVE |
| `1000000004` | Azriansyah Danko | 500.000,00 IDR | FROZEN |

Reset data: `docker compose down -v && docker compose up --build -d`.

## Menjalankan tanpa Docker untuk aplikasi

Butuh Java 21+, Maven 3.9+, dan PostgreSQL 17 yang bisa diakses.

```bash
docker compose up -d db   # atau siapkan PostgreSQL sendiri
DB_URL=jdbc:postgresql://localhost:5432/fund_transfer DB_USERNAME=fund_transfer DB_PASSWORD=fund_transfer \
API_KEYS=demo-api-key-change-me mvn spring-boot:run
```

Atau dengan `.env` dan Compose hanya untuk database.

## Test

```bash
mvn test      # unit test saja, tanpa Docker
mvn verify    # unit test + integration test Testcontainers
```

Integration test butuh Docker daemon aktif (Testcontainers memakai `postgres:17-alpine`).

Cakupan:

- Unit: normalisasi hash, validasi service, kontrak controller, pemetaan SQLSTATE, token bucket, filter API key, filter rate limit.
- Integration (`TransferApiIntegrationTest`, `RateLimitIntegrationTest`):
  - alur transfer sukses dan isi ledger;
  - replay idempotency (termasuk normalisasi nominal dan spasi);
  - konflik idempotency, cakupan key per API key;
  - saldo kurang, akun tidak ada, akun sama, akun beku, mata uang salah, validasi, 401;
  - 12 request paralel dengan key sama: tepat satu `201`, sisanya `200`, satu transfer, dua mutasi;
  - request paralel dengan key sama tetapi payload beda: satu menang, sisanya `409`;
  - 20 debit paralel pada saldo 1.000.000: tepat 10 sukses, saldo akhir `0.00`, tidak ada saldo negatif;
  - transfer dua arah paralel: tanpa deadlock, total saldo tetap;
  - `balance_after` mutasi terakhir sama dengan saldo akun;
  - rate limit `429` + `Retry-After` dan request yang ditolak tidak menyentuh database.

## Batasan dan pengembangan lanjutan

- Rate limiter in-memory per instance. Multi-instance butuh Redis atau gateway.
- Idempotency key belum punya TTL. Untuk produksi, tambahkan pembersihan berkala atau partisi `transfers` per waktu.
- Hanya mata uang `IDR` yang didukung. Daftar ada di `TransferService` dan validasi mata uang akun ada di function.
- API key statis dari environment variable. Produksi: simpan hash di database atau secret manager, tambahkan rotasi.
- Belum ada endpoint query transfer atau riwayat. Lingkup tugas hanya satu endpoint POST.
- Koneksi database memakai password dari environment. Untuk produksi gunakan secret manager/TLS.
