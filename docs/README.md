# Fraud-Safe Digital Banking System

## Project Overview

A microservices-based digital banking platform with integrated AI-powered help-desk capabilities. The system provides:

- **Core banking operations**: User management, accounts, payments, transactions
- **Fraud detection**: Real-time fraud monitoring and prevention
- **AI help-desk**: Server-Sent Events (SSE) chat with AI agent

## Architecture

See `architectures/ARCHITECTURE.md` for detailed architecture documentation.

## Quick Start

```bash
# Start all services
docker-compose up -d

# Access the application
# API: http://localhost:8080
# PostgreSQL: port 5434
# Redis: port 6379
# RabbitMQ Management: http://localhost:15672
# Kafka UI: http://localhost:8080
```

## Components

- **services/user-service**: User authentication and profile management
- **services/fraud-detection**: Fraud detection and prevention
- **services/payment-service**: Payment processing and order management
- **client/help-desk**: AI-powered help-desk with SSE chat

## Documentation

- `architectures/ARCHITECTURE.md` - System architecture diagram and flow
- `data.md` - Postman test data and API specifications
- `../infrastructure/docker/docker-compose.yaml` - Core infrastructure services
- `../infrastructure/docker/docker-compose-messaging.yaml` - Messaging infrastructure (Kafka, RabbitMQ, Redis)

## API Testing

Import `data.md` into Postman for API testing. Key endpoints are documented with request/response examples.

## License

Proprietary - All rights reserved.