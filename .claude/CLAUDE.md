# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Telegram UserBot with Advanced AI - A Spring Boot 3.3.4 application (Java 21) that provides intelligent, personalized AI-driven interactions within Telegram chats using TDLight for Telegram API integration, DeepSeek/OpenAI for LLM responses, Kafka for asynchronous message processing, and PostgreSQL with R2DBC for reactive persistence.

## Build & Run Commands

### Build
```bash
mvn clean compile                    # Compile only
mvn clean package                    # Build JAR with tests
mvn clean package -DskipITs          # Build JAR skipping integration tests
mvn test                             # Run unit tests
mvn test -Dtest=ClassName           # Run specific test class
```

### Run Application
```bash
# Using Maven
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# Using JAR (after mvn package)
java -jar target/telegram-userbot-1.0.0.jar --spring.profiles.active=dev

# Using startup script (validates env and builds if needed)
./scripts/start-app.sh -p dev       # Development profile
./scripts/start-app.sh -p prod      # Production profile
```

### Docker & Infrastructure
```bash
# Python scanner (in Telegram_scaner directory)
docker-compose up -d                 # Start scanner service

# Database (if using external PostgreSQL)
docker-compose -f <path-to-db-compose> up -d
```

## High-Level Architecture

### Message Flow
1. **Ingestion**: TelegramListenerService receives UpdateNewMessage from TDLight
2. **Persistence**: MessagePersistenceService stores message to PostgreSQL (bot.messages table)
3. **Media Handling**: MediaStorageService downloads/stores media files asynchronously
4. **Notification**: KafkaMessageProducerService publishes event to Kafka topic
5. **Processing**: KafkaMessageConsumerService consumes message
6. **Context Analysis**: ConversationAnalysisService analyzes recent conversation context and topic complexity
7. **Decision**: ResponseDecisionEngine determines if/how to respond based on:
   - TriggerCondition rules (keywords, reply patterns, time windows)
   - RateLimits (messages per hour, tokens per day)
   - TopicRestrictions (forbidden topics/patterns)
   - CooldownService (anti-spam, bot detection avoidance)
   - CrossChannelResponseFilter (deduplication across chats)
8. **Context Building**: MessageContextService gathers relevant message history
9. **Generation**: LlmServiceFacade orchestrates multi-stage AI response:
   - Stage 1: Initial response via EnhancedLlmService (with templates, search results)
   - Stage 2: Humanization via HumanizedLlmService (persona, naturalness)
   - Stage 3: Refinement via ResponseRefinerService (anti-detection)
10. **Humanization**: Final touches applied:
    - ResponseTimingService calculates realistic delays (typing speed simulation)
    - PersonaService applies personality traits
    - AntiDetectionService monitors patterns and triggers emergency responses if needed
11. **Delivery**: TelegramMessageSender sends response back to Telegram with typing indicators

### Service Layer Organization
- `admin`: Administrative operations (status, config export/import)
- `command`: Telegram command handlers (/delete_my_messages, /list_channels)
- `config`: Chat configuration management (templates, triggers, LLM parameters)
- `decision`: Response decision logic (when/why to respond)
- `generation`: AI response generation and refinement
- `humanization`: Anti-detection, persona management, response variation
- `llm`: LLM integrations (DeepSeek, Enhanced LLM, Humanized LLM)
- `orchestration`: Complex workflow coordination (cross-channel responses)
- `persistence`: Database operations via R2DBC repositories
- `personalization`: User-specific AI adjustments based on communication patterns
- `processing`: Core message processing pipeline and rate limiting
- `search`: Web search integration for context-aware responses
- `startup`: Initial chat discovery and message synchronization
- `sync`: Background message history synchronization jobs
- `tracking`: Metrics and monitoring

### Key Domain Models
- `MessageEntity`: Telegram messages with content, media paths, metadata
- `Channel`: Telegram chats (groups, channels, private chats)
- `ChatConfig`: Per-chat AI configuration (triggers, templates, LLM settings)
- `User`: User profiles with personalization settings and communication styles
- `ResponseTemplate`: Predefined response structures for AI
- `TriggerCondition`: Rules for when bot should respond
- `LlmParameters`: LLM-specific settings (model, temperature, maxTokens)
- `SearchConfig`: Web search configuration per chat
- `SyncJob`: Background sync job tracking

### Dual-Language System
- **Java (Spring Boot)**: Main application with AI, persistence, Kafka integration
  - Owns database schema via Liquibase (bot.* and tgscan.* schemas)
  - Real-time message ingestion via TDLight
  - Response generation and delivery
  - REST API for administration
  - Scheduled tasks (Python script execution, importance recalculation)

- **Python (Telegram_scaner)**: Channel discovery and ranking in Docker
  - Channel discovery via watch terms (app.py)
  - Candidate processing from mentions/invites (discover.py)
  - Seeding from already-joined channels (seed_joined.py)
  - Channel ranking and scoring (rank.py)
  - Writes to tgscan.channels, tgscan.messages, tgscan.channel_candidates
  - Called by Java via PythonExecutionService (scheduled or on-demand)
  - Does NOT manage schema (read-only for schema, write for data)

### Events & Alerts System
The application includes a sophisticated event detection and publishing system:

1. **Event Detection** (EventWatcherService):
   - Polls bot.messages for patterns indicating significant events
   - Uses SQL analytics to detect anomalies (message spikes, keyword clusters)
   - Configurable confidence thresholds and severity levels
   - Deduplication via TTL window

2. **Event Publishing** (EventPublisherService):
   - Subscribes to detected events via bot.post_subscriptions
   - Renders events as formatted messages (TelegramPostRenderer)
   - Publishes to designated Telegram channels
   - Tracks publication status in bot.posted table

3. **Configuration**:
   - `events.watcher.enabled`: Enable/disable event detection
   - `events.publisher.enabled`: Enable/disable event publishing
   - Configured via application.yml (poll intervals, batch sizes, thresholds)

### Cross-Channel Response Orchestration
Special workflows for responding across different chats:

- **CrossChannelResponseFilter**: Prevents duplicate responses to same topic across channels
- **HumanLikeResponseOrchestrator**: Coordinates complex multi-message interactions
- Configuration scripts in `scripts/` for setting up cross-channel responders:
  - `setup_cross_channel_responder_v2.sh`: Latest cross-channel setup
  - `configure_target_trigger.sh`: Configure trigger patterns
  - `fix_trigger_config.sh`: Fix common trigger misconfigurations

## Configuration & Profiles

Profiles: dev, test, prod, docker

### Required Environment Variables
```bash
# Telegram API
TELEGRAM_API_ID=           # From my.telegram.org
TELEGRAM_API_HASH=
TELEGRAM_PHONE_NUMBER=

# Database
DATABASE_HOST=localhost
DATABASE_PORT=5432
DATABASE_NAME=news_aggregator_db
DATABASE_USERNAME=
DATABASE_PASSWORD=

# LLM (at least one required)
DEEPSEEK_API_KEY=         # Primary LLM service
OPENAI_API_KEY=           # Alternative LLM service

# Kafka
KAFKA_BOOTSTRAP_SERVERS=localhost:9092
```

### Key Configuration Files
- `src/main/resources/application.yml`: Base configuration
- `src/main/resources/application-dev.yml`: Development overrides
- `src/main/resources/db/changelog/db.changelog-master.yaml`: Liquibase migrations
- `src/main/resources/persona/*.yml`: AI persona definitions

## Database Schema
Liquibase-managed PostgreSQL with schemas: bot (main), tgscan (scanner), public

### Bot Schema (Main Application)
Core tables:
- `messages`: All Telegram messages with content, metadata, importance scores
- `channels`: Chat/channel information with scoring and configuration
- `users`: User profiles with communication patterns and personalization
- `chat_configs`: Per-chat AI configuration and behavior settings

Configuration tables:
- `response_templates`: Predefined response structures with tone/style/format
- `trigger_conditions`: Rules defining when bot should respond (keywords, patterns, time windows)
- `llm_parameters`: LLM-specific settings (model, temperature, maxTokens, topP)
- `rate_limits`: Message and token quotas per chat
- `topic_restrictions`: Forbidden topics and patterns per chat

Feature tables:
- `search_configs`: Web search settings per chat
- `search_results`: Cached search results with TTL
- `sync_jobs`: Background message sync job tracking with status
- `llm_queries`: LLM interaction logging with phases (initial, humanized, refined)
- `llm_query_messages`: Individual messages within LLM queries
- `response_variations`: Human-like response patterns for anti-detection
- `events`: Detected significant events (message spikes, anomalies)
- `post_subscriptions`: Event subscription rules for publishing
- `posted`: Published event tracking

### TGScan Schema (Python Scanner Integration)
- `channels`: Discovered channels with scores, weights, join status
- `messages`: Message copies for ranking and importance calculation
- `channel_candidates`: Potential channels from mentions/invites
- Database functions: `fn_refresh_all()`, `fn_recalc_importance()`

### Key Patterns
- **R2DBC**: All repositories use reactive R2DBC (return Mono<T> or Flux<T>)
- **Timeout**: Repository calls should use `.timeout(Duration.ofSeconds(5))` pattern
- **Transactions**: Use `@Transactional` sparingly; prefer explicit TransactionalOperator for complex flows
- **Schema Migrations**: Only modify schema via Liquibase changesets in `db/changelog/changes/`

## Testing Approach
- Uses Testcontainers for PostgreSQL and Kafka integration tests
- Reactive testing with reactor-test (StepVerifier)
- MockWebServer for LLM API mocking
- BaseIntegrationTest provides common test infrastructure
- Tests use ephemeral resources and clean state initialization

## Technology Stack
- Java 21 with preview features enabled
- Spring Boot 3.3.4 (WebFlux, R2DBC, Kafka, Cache, Scheduling)
- Project Reactor (reactive programming)
- TDLight Java (Telegram client, native classifier: macos_arm64)
- openai-java 1.4.1 (DeepSeek API client)
- PostgreSQL with R2DBC driver
- Liquibase (JDBC-based migrations)
- Kafka (message queue)
- Caffeine & Guava (caching)
- Testcontainers, Awaitility, MockWebServer (testing)

## Coding Standards (Elegant Objects Principles)

### Design Principles
- DDD paradigm must be respected
- Elegant Objects design principles must be respected
- Implementation inheritance must be avoided (subtyping is allowed)
- Immutable objects must be favored over mutable ones
- Getters and setters must be avoided
- Class names may not end with -er suffix
- Utility classes and static methods in classes are strictly prohibited
- Methods must be declared in interfaces and implemented in classes
- All classes must be declared final

### Method & Variable Rules
- Variable names must be single nouns, never compound or composite
- Method names must be single verbs (or nouns per CQRS), never compound or composite
- Method bodies may not contain blank lines or comments
- Methods must never return null; null may not be passed as argument
- Constructors may only contain assignment statements
- Exception messages must include as much context as possible
- Error and log messages must be single sentences without periods

### Class Structure
- Every class must have exactly one primary constructor; secondary constructors must delegate
- Every class may encapsulate no more than four attributes
- Every class must encapsulate at least one attribute
- Every class and method must have docblocks in English (UTF-8)

### Testing Requirements
- Every bug must be reproduced by a unit test before being fixed
- Every new feature must be covered by a unit test before implementation
- Every test case may contain only one assertion (last statement)
- Tests must be named as full English sentences describing behavior
- Tests must use random/irregular inputs (non-ASCII strings)
- Tests may not use setUp/tearDown, static literals, or shared state
- Tests should not use mocks; favor fake objects and stubs
- Tests must use Hamcrest matchers if available
- Tests must verify multi-threaded behavior and use timeouts
- Test method names must spell "cannot" and "dont" without apostrophes

### Change Management
- All CI workflows must pass before code review
- The existing code structure must not be changed without strong reason
- Minor inconsistencies and typos in the existing code may be fixed

## Important Implementation Notes

### Reactive Programming Patterns
- All database operations return `Mono<T>` or `Flux<T>` (never block)
- Use `.flatMap()` for chaining async operations, `.map()` for sync transformations
- Apply `.timeout(Duration.ofSeconds(5))` to prevent hanging operations
- Handle errors with `.onErrorResume()` or `.onErrorReturn()` rather than try-catch
- Subscribe execution happens only when `.subscribe()` or `.block()` is called

### Anti-Detection System
The bot implements sophisticated anti-detection mechanisms:
- **Pattern Monitoring**: Tracks response frequency, timing patterns, keyword usage
- **Emergency Response**: Triggers when detection risk exceeds threshold (0.7)
- **Cooldown System**: Implements dynamic delays between responses
- **Persona Variation**: Rotates between different communication styles
- **Response Timing**: Simulates human typing speed and reading time
- **Bot Suspicion Detection**: Monitors for accusations of being a bot and adjusts behavior

### TDLight Integration
- TDLib runs in-process with native libraries (platform-specific: macos_arm64, linux_amd64, etc.)
- Database directory (`tdlib_db/`) stores authorization and chat state
- Files directory (`tdlib_files/`) stores downloaded media
- Connection managed by TelegramConnectionCoordinator
- Updates received via TelegramListenerService callback pattern

### Kafka Message Processing
- Topic: `telegram` (configurable via `kafka.topic.incoming-messages`)
- Messages contain: `chatId`, `messageId`, `timestamp`
- Consumer group: `telegram-user-bot` (configurable)
- Manual commit mode for reliability
- Idempotent processing (duplicate messages ignored)

### Configuration Management
Configuration can be managed via REST API endpoints:
- Copy config between chats: `POST /api/config/{chatId}/copy`
- Export/import config: `GET/POST /api/config/{chatId}/export`
- Update templates: `PUT /api/config/{chatId}/templates/{templateId}`
- Manage triggers: `POST/PUT/DELETE /api/config/{chatId}/triggers`
- Setup scripts in `scripts/` provide CLI-based configuration

### Common Troubleshooting
- **Liquibase fails**: Check `DATABASE_USERNAME` has schema creation permissions
- **TDLight authorization**: Delete `tdlib_db/` directory to re-authorize
- **Kafka connection**: Verify `KAFKA_BOOTSTRAP_SERVERS` is accessible
- **LLM timeout**: Increase `DEEPSEEK_TIMEOUT` environment variable
- **Python scripts fail**: Ensure Docker is running and Python container has DB access
- **Cross-channel responses not working**: Check CrossChannelResponseFilter is enabled in ChatConfig