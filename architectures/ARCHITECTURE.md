# Fraud-Safe Digital Banking System - Architecture

## Overview

This document describes the architecture of the **Fraud-Safe Digital Banking System**, a microservices-based platform for digital banking with integrated AI-powered help-desk capabilities. The system processes financial transactions, detects fraud, and provides AI-assisted customer support through server-sent events (SSE).

```
┌─────────────────────────────────────────────────────────────────┐
│                      CLIENT LAYER                                 │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────┐ │
│  │  React UI       │  │   Browser/Vis   │  │  SSE Client     │ │
│  │  (Chat Interface)│ │  (Visitor)      │  │   (Events)      │ │
│  └─────────────────┘  └─────────────────┘  └─────────────────┘ │
│           │                   │                   │              │
│           ▼                   ▼                   ▼              │
│  ┌────────────────────────────────────────────────────────────┐ │
│  │                    EDGE SECURITY                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Rate Limiter    │  │ CORS Filter     │  │ IP Validation│ │ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  └────────────────────────────────────────────────────────────┘ │
│           │                   │                   │              │
│           ▼                   ▼                   ▼              │
│  ┌────────────────────────────────────────────────────────────┐ │
│  │                    SERVICE LAYER (Spring Boot)               │ │
│  │                                                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Agent API       │  │ AI Orchestrator │  │    Cache    │ │ │
│  │  │ /api/agent/chat│  │ (reactive)      │  │ agent data  │ │ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  │                                                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Guardrail       │  │ Chat Memory     │  │ Tool Observer │ │ │
│  │  │ (input/output)  │  │ (message window)│  │ (events)    │ │ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  │                                                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Tool Calling    │  │  Tool Loop      │  │   Model     │ │ │
│  │  │ (advisor chain) │  │               │  │ (OpenAI/Nvidia)││ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  └────────────────────────────────────────────────────────────┘ │
│           │                   │                   │              │
│           ▼                   ▼                   ▼              │
│  ┌────────────────────────────────────────────────────────────┐ │
│  │                    TOOLS & DATA LAYER                        │ │
│  │                                                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Profile         │  │   Blogs         │  │   Certs     │ │ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  │                                                             │ │
│  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │
│  │  │ Projects        │  │   Skills        │  │  Data Sources││ │
│  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │
│  │                                                             │ │
│  │  ┌──────────────────────────────────────────────────────┐ │ │
│  │  │                       Kafka / RabbitMQ                 │ │ │
│  │  │  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────┐ │ │ │
│  │  │  │   Kafka         │  │   RabbitMQ      │  │    Redis    │ │ │ │
│  │  │  │ (transactions, │  │ (messaging,     │  │ (cache,     │ │ │ │
│  │  │  │   events)       │  │   coordination) │  │   sessions) │ │ │ │
│  │  │  └─────────────────┘  └─────────────────┘  └─────────────┘ │ │ │
│  │  └──────────────────────────────────────────────────────┘ │ │
│  └────────────────────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────────────────┘
```

---

## Component Details

### 1. Client Layer
- **React UI**: Chat interface for user interaction
- **Browser/Visitor**: User's web browser
- **SSE Client**: Subscribes to Server-Sent Events for real-time streaming

### 2. Edge Security
- **Rate Limiter**: IP + chat-based rate limiting
- **CORS Filter**: Strict origin validation
- **IP Validation**: Geolocation and IP reputation checks

### 3. Service Layer (Spring Boot)
- **Agent API** (`/api/agent/chat`): Entry point for chat requests
- **AI Orchestrator**: Reactive coordinator that manages the AI workflow
- **Cache**: Agent data caching (conversation state, context)
- **Guardrail**: Input/output validation and security checking
- **Chat Memory**: Message window / conversation history
- **Tool Observer**: Emits domain events for tool operations
- **Tool Calling**: Advisor chain that decides which tools to call
- **Model**: OpenAI / Nvidia Nemotron LLM integration

### 4. Tools & Data Layer
- **Profile**: User profile data source
- **Blogs**: Blog/content data source
- **Certs**: Certifications data source
- **Projects**: Project portfolio data source
- **Skills**: User skills data source
- **Data Sources**: 
  - **Portfolio Site**: Scraped using Jsoup
  - **LinkedIn**: Jsoup + authentication checks
  - **GitHub API**: Repositories and skills extraction

### 5. Messaging Infrastructure
- **Kafka**: Transaction events, system events, async communication
- **RabbitMQ**: Messaging coordination, command patterns
- **Redis**: Cache layer, session storage, fast data access

---

## Data Flow

### Chat Request Flow (SSE)

1. **Client** sends chat request via HTTPS to `POST /api/agent/chat`
2. **Edge Security** (Rate Limiter + CORS) validates the request
3. **Agent API** receives request and forwards to **AI Orchestrator**
4. **AI Orchestrator** processes through advisor chain:
   - **Guardrail** validates input/output
   - **Chat Memory** retrieves conversation context
   - **Tool Observer** monitors tool operations
   - **Tool Calling** decides tool execution
5. **Tools** interact with data sources (GitHub, LinkedIn, Portfolio)
6. **Model** (OpenAI/Nvidia) generates response
7. **SSE Stream** streams tokens back to client

### Messaging Flow

```
Client Request
       │
       ▼
Edge Security
       │
       ▼
Agent API
       │
       ├─► Kafka (publish event)
       ├─► RabbitMQ (send command)
       └─► AI Orchestrator
           │
           ▼
        Advisor Chain
           │
       ┌──┼──┐
       │  │  │
   Guardrail  Memory  Tool Observer
       │  │  │
       ▼  ▼  ▼
    Tool Loop   Model
       │        │
       ▼        ▼
    Tools    Response
       │        │
       ▼        ▼
    Kafka    SSE Stream
       │        │
       ▼        ▼
   Redis     Client
```

---

## Technology Stack

| Layer | Technology |
|-------|-----------|
| **Frontend** | React, TypeScript, HTML/CSS |
| **Backend** | Spring Boot 3.x, Java 17 |
| **Messaging** | Apache Kafka, RabbitMQ, Redis |
| **Database** | PostgreSQL |
| **AI/ML** | OpenAI API, Nvidia Nemotron, LangChain concepts |
| **Tools** | Jsoup (web scraping), GitHub API, LinkedIn API |
| **Container** | Docker, Docker Compose |
| **Testing** | JUnit 5, Postman, Playwright |

---

## Docker Services

The system is orchestrated via Docker Compose with the following services:

- **postgres**: Primary database (bank database)
- **redis**: Cache and session store
- **rabbitmq**: Message broker for coordination
- **kafka**: Event streaming platform
- **kafka-ui**: Web UI for Kafka topic inspection
- ** microservices**: user-service, fraud-detection, payment-service
- **help-desk**: AI agent service with SSE capabilities

---

## API Endpoints (Key)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/agent/chat` | POST | Chat with AI agent (SSE) |
| `/api/agent/health` | GET | Health check |
| `/api/auth/register` | POST | User registration |
| `/api/auth/login` | POST | User login |
| `/api/accounts` | POST | Create account |
| `/api/payments` | POST | Create payment order |
| `/api/transactions` | POST | Initiate transaction |

---

## Security Flow

1. Request → Edge Security (Rate Limiter + CORS)
2. JWT Authentication → Token validation
3. Role-based access control
4. Guardrail validation (input/output)
5. Data source access control

---

## Deployment

```bash
# Start all services
docker-compose up -d

# Or use Docker Compose for messaging
docker-compose -f docker-compose-messaging up -d
```

For development, use the included shell scripts:
- `data\SIMPLE_RUN.bat` / `data\SIMPLE_RUN.sh`