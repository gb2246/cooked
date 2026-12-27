# COOKED

A cooking assistant: tell it what you're in the mood for (sweet, savoury, quick, healthy), your diet, budget and allergies, and it suggests dishes and turns them into full recipe cards.

- **Frontend:** React (`my-chat-app/`), hosted on Vercel
- **Backend:** Spring Boot, Java 17 (`src/`), hosted on Render with Docker
- **Database:** MySQL (TiDB Cloud online), passwords hashed with BCrypt
- **AI:** GPT-4o-mini through OpenRouter

## Run it on your laptop

1. Copy `.env.example` to `.env` (next to `pom.xml`) and fill in your OpenRouter key and local MySQL password.
2. Backend: `mvn spring-boot:run` (or press Run in VS Code). It starts on http://localhost:8080.
3. Frontend: `cd my-chat-app && npm install && npm start`. It opens http://localhost:3000.

Secrets live only in `.env` (ignored by git) and in the hosting settings, never in the code.

## Staying fast

The free Render server sleeps after 15 minutes without visitors, which made the first visit slow. An UptimeRobot monitor checks `/api/health` every 5 minutes, so the server stays awake and I get an email if it ever goes down.

Designed and built by **Gayatri Bedekar**.

## Staying fast

The free Render server sleeps after 15 minutes without visitors, which made the first visit slow. An UptimeRobot monitor checks `/api/health` every 5 minutes, so the server stays awake and I get an email if it ever goes down.

Designed and built by **Gayatri Bedekar**.
