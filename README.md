<div align="center">

# 🎭 El Deseo de Existir — Ticketing

**A ticketing platform with an interactive seat map, expiring holds and an admin panel.**
Built and running in production for the 2026 show by [Epifanía Dance](https://www.instagram.com/epifaniadance/) (Sala Mayor, Facultad de Derecho, UNC — Córdoba, Argentina).

[![CI](https://github.com/Marcovf9/gestion-entradas/actions/workflows/ci.yml/badge.svg?branch=produccion)](https://github.com/Marcovf9/gestion-entradas/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5-6DB33F?logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-18-61DAFB?logo=react&logoColor=black)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)
![Render](https://img.shields.io/badge/Deploy-Render-46E3B7?logo=render&logoColor=black)

[**🌐 Live site**](https://entradas-frontend.onrender.com) ·
[**📘 API docs (Swagger)**](https://entradas-backend.onrender.com/swagger-ui/index.html)

<sub>The site runs on Render's free tier: if nobody has visited for a while, the first load can take about a minute to wake up. The public UI is in Spanish, since that is the audience of the show.</sub>

<img src="docs/screenshots/home-escritorio.jpg" alt="Ticketing site landing page" width="860">

</div>

---

## What problem does it solve?

The show has 300 seats in three price categories, and payment is coordinated over WhatsApp. The system lets **each buyer pick seats on the venue's seat map**, **hold them for 30 minutes** and send a pre-written WhatsApp message, while **the organizers confirm the payment from an admin panel** and the seats become sold. If the payment never arrives, **the seats are released automatically**.

It deliberately does not integrate a payment gateway: payment is arranged directly between the organization and each buyer. What the system does guarantee is that **a seat is never sold twice**.

## Screenshots

### Public site (mobile-first)

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home-celular.jpg" width="230" alt="Landing page on mobile"><br><sub><b>Landing page</b></sub></td>
    <td align="center"><img src="docs/screenshots/plano-celular-completo.jpg" width="230" alt="Full seat map on mobile"><br><sub><b>Full map, no horizontal scroll</b></sub></td>
    <td align="center"><img src="docs/screenshots/plano-celular-zoom.jpg" width="230" alt="Zoomed seat map on mobile"><br><sub><b>One tap zooms into an area</b></sub></td>
    <td align="center"><img src="docs/screenshots/confirmacion-celular.jpg" width="230" alt="Reservation screen with countdown"><br><sub><b>Reservation with countdown</b></sub></td>
  </tr>
</table>

<img src="docs/screenshots/plano-escritorio.jpg" alt="Seat map and selection summary on desktop" width="860">

### Admin panel

<table>
  <tr>
    <td><img src="docs/screenshots/admin-reservas.jpg" alt="Reservations pending payment"><br><sub><b>Reservations</b>: grouped by buyer, with confirm payment / release.</sub></td>
    <td><img src="docs/screenshots/admin-ventas.jpg" alt="Confirmed sales"><br><sub><b>Sales</b>: search, cancellation and CSV export.</sub></td>
  </tr>
</table>

<details>
<summary>More screenshots: price editing and link-sharing preview</summary>

<img src="docs/screenshots/admin-precios.jpg" alt="Category and price editing" width="640">

The card shown when the link is shared on WhatsApp, Instagram or X (Open Graph / Twitter Cards):

<img src="docs/screenshots/compartir-link.jpg" alt="Link preview card" width="640">

</details>

> Names and data in the admin screenshots are fictitious (demo database).

## Features

**For buyers**
- A faithful map of the venue (300 seats): rows of different length, one row offset by half a seat and a control booth in the middle, all drawn from data rather than a hard-coded layout.
- Select up to 10 seats with a live total, price categories by color and how many seats are left in each.
- Reservation with validation, a 30-minute expiry and a pre-written WhatsApp message.
- The reservation screen **syncs itself with the server**: it switches to "Payment confirmed!" when the admin confirms, or warns if the hold was released.
- Availability refreshes every 20 seconds, and if someone else takes a seat you had selected it is removed from your selection with a notice.
- On mobile the full map is visible right away and zooms in on tap; keyboard accessible and labeled for screen readers.

**For administrators** (`/#/admin`)
- JWT login, with a mandatory password change on first use.
- Stats: sold, held, available, collected and pending revenue.
- Confirm payment or release **per seat group** (a 4-seat reservation is a single card), cancel sales, search and export the attendee list to CSV.
- **Door check-in on the day of the show:** look a buyer up by national ID or name, see how many seats they bought, and mark entry **seat by seat** — if 4 of a 5-seat purchase arrive now, mark those 4 and the fifth stays pending for whoever shows up later. A seat can't be checked in twice (the second attempt is rejected, even from another phone), and a mistaken check-in can be undone.
- Edit category prices, names and colors, and the event details (date, time, venue) without touching code.

## Technical decisions worth a look

| Topic | What I did | Why |
| --- | --- | --- |
| **Never sell a seat twice** | Pessimistic lock (`SELECT … FOR UPDATE`) on the requested seats inside the reservation transaction. | Read-then-update is not enough under concurrency. A test fires two simultaneous reservations for the same seat from two threads and verifies that only one wins. |
| **Expiring holds** | A job scheduled every 60 s plus a defensive check inside the reservation itself. | An expired seat is released even if the job has not run yet. |
| **Spring AOP self-invocation bug** | A `@Transactional(REQUIRES_NEW)` method called from the same class bypasses the proxy and kept running in a *read-only* transaction. | Found by testing against a real Postgres (H2 did not reproduce it), which is why the integration tests run against Postgres. Covered by regression tests. |
| **Data-driven seat map** | Each seat stores its position (`pos_x`, in half-seat units) and the booth is a map element. | A new venue or event needs no front-end change. A test migrates from scratch and verifies the geometry (seats per row, no overlaps, booth position). |
| **Versioned migrations** | Flyway (V1–V5). Production data changes ship as a new migration, never by editing an old one. | V4 (price change and a new category) was tested from scratch and against a database with existing sales, and tolerates empty databases. |
| **Time zone** | Pins `America/Argentina/Cordoba` and responses include `segundosRestantes` (seconds remaining). | Expirations are zone-less `LocalDateTime`s and the cloud server runs in UTC: without this, the countdown was off by 3 hours. |
| **Security** | Stateless JWT, BCrypt passwords, Bean Validation, CORS via environment variable, per-IP rate limit on reservations, initial admin from environment variables. | Minimal public surface: only reading the map and creating reservations; everything else requires a token. |
| **Truly mobile-first** | A full-map view with tiny seats and "tap to zoom", reservation state kept in sync, no UI library. | A screenshot of the site on a phone showed only 13 of 19 columns; the map was redesigned from that. |
| **Infrastructure as code** | A single `render.yaml` (Blueprint) creates the database, the API (Docker) and the static site, and wires up the database credentials. | Recreating everything from scratch takes minutes and no secrets are copied by hand. |

## Architecture

```mermaid
flowchart LR
    U["👤 Buyer / Admin<br/>(browser)"] -->|HTTPS| FE["React + Vite frontend<br/><i>Render · Static Site</i>"]
    FE -->|REST + JWT| API["Spring Boot 3.5 API<br/><i>Render · Web Service (Docker)</i>"]
    API -->|JPA + Flyway| DB[("PostgreSQL 16<br/><i>Render</i>")]
    API -.->|optional SMTP| MAIL["✉️ Confirmation email"]
    U -.->|"wa.me link"| WA["💬 Organizer's WhatsApp"]
```

### Purchase flow

```mermaid
sequenceDiagram
    actor C as Buyer
    participant F as Frontend
    participant A as API
    participant D as Postgres
    actor Ad as Admin

    C->>F: Picks seats and fills in their details
    F->>A: POST /api/reservas
    A->>D: SELECT … FOR UPDATE (locks the seats)
    A->>D: estado = RESERVADA, expires in 30 min
    A-->>F: 200 · seats + segundosRestantes
    F-->>C: Countdown + WhatsApp button
    C->>Ad: WhatsApp message and payment
    Ad->>A: POST /api/reservas/confirmar (JWT)
    A->>D: estado = VENDIDA
    F-->>C: "Payment confirmed!" (updates itself)
    Note over A,D: If payment never arrives, a job releases the hold on expiry
```

### Data model

```mermaid
erDiagram
    EVENTOS ||--o{ ZONAS : "has categories"
    ZONAS ||--o{ BUTACAS : groups
    EVENTOS ||--o{ ELEMENTOS_MAPA : "drawn on the map"

    EVENTOS {
        bigint id PK
        varchar nombre
        date fecha
        time hora
        varchar lugar
        boolean activo
    }
    ZONAS {
        bigint id PK
        bigint evento_id FK
        varchar nombre
        int precio
        varchar color
        int display_order
    }
    BUTACAS {
        bigint id PK
        bigint zona_id FK
        int fila
        int columna
        int pos_x "position in half-seat units"
        varchar estado "DISPONIBLE · RESERVADA · VENDIDA · BLOQUEADA"
        varchar cliente_nombre
        varchar cliente_dni
        varchar cliente_email
        timestamp reserva_hasta
    }
    ELEMENTOS_MAPA {
        bigint id PK
        bigint evento_id FK
        varchar etiqueta "e.g. CABINA"
        int fila
        int pos_x
        int ancho
    }
```

> Table and field names are in Spanish because the domain and the data are (`butacas` = seats, `zonas` = price categories, `reservas` = reservations).

## API

Interactive docs are at [`/swagger-ui/index.html`](https://entradas-backend.onrender.com/swagger-ui/index.html).

| Method and path | Access | Description |
| --- | --- | --- |
| `GET /api/eventos` | public | Active events |
| `GET /api/eventos/{id}/zonas` · `/butacas` · `/elementos` | public | Categories, seats with their status, and map elements |
| `POST /api/reservas` | public · rate limited | Reserve seats (lock + expiry) |
| `POST /api/auth/login` | public | Returns a JWT |
| `GET /api/reservas/activas?eventoId=` · `/vendidas?eventoId=` | admin | Pending reservations and sales, with buyer details |
| `POST /api/reservas/confirmar` · `/liberar` | admin | Confirm payment, or release/cancel a seat group |
| `POST /api/auth/cambiar-password` | admin | Change password |
| `PUT /api/admin/eventos/{id}` · `/api/admin/zonas/{id}` | admin | Edit the event and its categories |
| `GET /api/health` | public | Health check |

## Stack

- **Backend:** Java 21, Spring Boot 3.5 (Web, Data JPA, Security, Validation, Mail), JJWT, Flyway, springdoc-openapi, Lombok.
- **Database:** PostgreSQL 16.
- **Frontend:** React 18, Vite 5, axios. Hand-written CSS, no UI library.
- **Quality:** 31 integration tests against a real Postgres (JUnit 5 + MockMvc) and GitHub Actions with a Postgres service.
- **Deploy:** Render (Blueprint) with a multi-stage Docker build for the API.

## Repository layout

```
├── backend/                 Spring Boot API
│   └── src/main
│       ├── java/…/entradas  controllers · services · repositories · models · dto · security · config · exception
│       └── resources/db/migration   V1…V5 (Flyway)
├── frontend/                React + Vite site
│   └── src                  components/{public,admin,ui} · hooks · services · utils · styles
├── docs/screenshots/        Screenshots used in this README
├── docker-compose.yml       Postgres for local development
├── render.yaml              Infrastructure: database + API + static site
└── .github/workflows/ci.yml Backend tests, frontend build, Docker image build
```

## Running it locally

Requirements: Java 21, Node 20+ and Docker (or your own Postgres).

```bash
# 1) Database (Postgres 16)
docker compose up -d

# 2) Backend on http://localhost:8080  (Flyway creates the tables and loads the event)
cd backend
ADMIN_DEFAULT_EMAIL=admin@example.com ADMIN_DEFAULT_PASSWORD=change-me-now ./mvnw spring-boot:run

# 3) Frontend on http://localhost:5173
cd ../frontend
npm install
npm run dev
```

- Ticket site: `http://localhost:5173` · Admin: `http://localhost:5173/#/admin`.
- `ADMIN_DEFAULT_*` is only used if no admin exists yet, and the panel forces a password change on first login.

### Tests

The tests run against a real Postgres and **wipe the database** they use (one of them migrates from scratch), so they need a separate database:

```bash
docker compose exec db createdb -U postgres entradas_test
cd backend && ./mvnw test
```

### Environment variables

| Variable | Where | Purpose | Default |
| --- | --- | --- | --- |
| `SPRING_DATASOURCE_URL` *or* `SPRING_DATASOURCE_HOST` / `_PORT` / `_DBNAME` | backend | Postgres connection | `localhost:5432/entradas` |
| `SPRING_DATASOURCE_USERNAME` / `_PASSWORD` | backend | Database credentials | `postgres` / `postgres` |
| `JWT_SECRET` | backend | Token signing key (use a long random value) | development value |
| `ADMIN_DEFAULT_EMAIL` / `ADMIN_DEFAULT_PASSWORD` | backend | Initial admin (only if none exists) | — |
| `CORS_ALLOWED_ORIGINS` | backend | Allowed origins, comma-separated | `http://localhost:5173` |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` | backend | SMTP for confirmation emails (optional) | disabled |
| `VITE_API_URL` | frontend | Backend URL, including `/api` | `http://localhost:8080/api` |
| `VITE_WHATSAPP_PHONE` | frontend | Number that receives reservations (international format) | the organization's number |
| `VITE_INSTAGRAM_USER` | frontend | Instagram handle shown in the footer | `epifaniadance` |

## Deployment

`render.yaml` is a [Render Blueprint](https://render.com/docs/blueprint-spec): under **New → Blueprint** you connect the repo and Render creates the database, the API and the static site, wiring the database host, user and password without copying any secret. You only need to set `JWT_SECRET` and the initial admin.

Branch flow: `feature/*` → PR to `develop` → PR from `develop` to `produccion`. **Render deploys only from `produccion`**, and CI runs on every push and on PRs targeting `develop` and `produccion`.

## Limitations and next steps

- **No payment gateway:** a product decision (payment is coordinated over WhatsApp). Integrating Mercado Pago would allow automatic payment confirmation.
- **No automated frontend tests:** CI currently only checks that it builds. Next would be Vitest for the logic and Playwright for the purchase flow.
- **In-memory rate limit:** fine for a single instance; with several you would move it to Redis or the edge.
- **Single administrator:** enough for this case; a users-and-roles model would be the natural next step.
- **Digital tickets:** the door check is done by looking the buyer up by national ID; a QR code per seat would make entry faster and work offline.

## Author and contact

Built by **Marco Vergara Faraón** as a real project for Epifanía Dance.

- 💼 LinkedIn: [marco-vergara-faraon](https://www.linkedin.com/in/marco-vergara-faraon-123bb2172)
- ✉️ Email: [marco.vf18@gmail.com](mailto:marco.vf18@gmail.com)
- 🐙 GitHub: [@Marcovf9](https://github.com/Marcovf9)

The code is published for portfolio purposes; the poster, logo and name of the show belong to Epifanía Dance.
