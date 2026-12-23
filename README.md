<div align="center">

# 🌐 API Gateway

**Единая защищённая точка входа в микросервисную платформу FitFlow**

[![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0.10-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.1.5-6DB33F?logo=spring)](https://spring.io/projects/spring-cloud)
[![Gateway](https://img.shields.io/badge/Spring%20Cloud%20Gateway-WebFlux-6DB33F?logo=spring)](https://spring.io/projects/spring-cloud-gateway)
[![Redis](https://img.shields.io/badge/Redis-rate%20limiting-DC382D?logo=redis)](https://redis.io/)
[![CI](https://github.com/Maru3022/API_Gateway/actions/workflows/main.yml/badge.svg?branch=security%2Fdisable-service-account-token)](https://github.com/Maru3022/API_Gateway/actions/workflows/main.yml)
[![Security](https://github.com/Maru3022/API_Gateway/actions/workflows/security.yml/badge.svg?branch=security%2Fdisable-service-account-token)](https://github.com/Maru3022/API_Gateway/actions/workflows/security.yml)
[![CodeQL](https://github.com/Maru3022/API_Gateway/actions/workflows/codeql.yml/badge.svg?branch=security%2Fdisable-service-account-token)](https://github.com/Maru3022/API_Gateway/actions/workflows/codeql.yml)

[FitFlow overview](https://github.com/Maru3022/project-hub) · [Actions](https://github.com/Maru3022/API_Gateway/actions) · [Открытый PR](https://github.com/Maru3022/API_Gateway/pull/11)

</div>

---

## Навигация

- [Назначение](#-назначение)
- [Маршруты](#-маршруты)
- [Путь запроса](#-путь-запроса)
- [Безопасность](#-безопасность)
- [Отказоустойчивость и наблюдаемость](#-отказоустойчивость-и-наблюдаемость)
- [Локальный запуск](#-локальный-запуск)

## 🎯 Назначение

API Gateway — edge-слой FitFlow. Он принимает HTTP-запросы, проверяет access token, применяет общие политики и маршрутизирует запросы к сервисам по Eureka service ID.

| Возможность | Реализация |
|---|---|
| Маршрутизация | Spring Cloud Gateway + Eureka LoadBalancer |
| Аутентификация | Валидация JWT на границе системы |
| Rate limiting | Redis token bucket |
| Resilience | Circuit Breaker и TimeLimiter через Resilience4j |
| Request context | Correlation ID и структурированные логи |
| CORS | Явно конфигурируемый allowlist origins |
| Diagnostics | Actuator, Prometheus и tracing |

## 🗺️ Маршруты

| Внешний путь | Сервис в Eureka | Назначение |
|---|---|---|
| **/api/users/** | trains-service | Пользовательские и тренировочные endpoints |
| **/api/cabinets/** | training-service | Тренировочные кабинеты |
| **/api/nutrition/** | training-nutrition | Питание и дневник |
| **/api/notifications/** | training-notification | Уведомления |
| **/api/recommendations/** | recommendation-service | Лента и рекомендации |
| **/api/saga/** | saga-orchestrator | Распределённые операции |

Маршруты используют discovery-based адресацию. Не добавляйте прямые адреса внутренних сервисов в качестве постоянной замены Eureka без явной причины и тестов.

## 🔄 Путь запроса

~~~mermaid
flowchart TD
    Client[Client] --> Correlation[Correlation ID filter]
    Correlation --> Logging[Structured logging]
    Logging --> JWT[JWT validation]
    JWT -->|valid / allowed| RateLimit[Redis rate limiter]
    JWT -->|invalid| Unauthorized[401 Unauthorized]
    RateLimit -->|allowed| CB[Circuit breaker]
    RateLimit -->|exceeded| TooMany[429 Too Many Requests]
    CB --> Discovery[Eureka + LoadBalancer]
    Discovery --> Service[Downstream service]
    CB -->|open / timeout| Fallback[Controlled fallback]
~~~

Фильтры дают единый путь обработки запросов. Детали порядка и условий включения фильтров задаются в исходном коде и конфигурации Gateway.

## 🔐 Безопасность

- Gateway проверяет подпись и срок действия JWT; он не является сервисом выпуска пользовательских токенов.
- Невалидный или просроченный Bearer token должен отклоняться до вызова downstream-сервиса.
- CORS origins задаются allowlist-конфигурацией. Для runtime-интеграции используется **GATEWAY_CORS_ALLOWED_ORIGINS**.
- Внутренние сервисы не следует публиковать напрямую в интернет: gateway trust boundary должен сохраняться.
- Секреты передаются через окружение/secret store и не хранятся в репозитории.

## 🛡️ Отказоустойчивость и наблюдаемость

| Механизм | Поведение |
|---|---|
| Circuit Breaker | Изолирует отказавший downstream-сервис |
| TimeLimiter | Ограничивает ожидание ответа |
| Redis rate limiter | Защищает сервисы от чрезмерной частоты запросов |
| Correlation ID | Позволяет связать gateway-лог с downstream-событиями |
| Prometheus | Экспорт метрик приложения |
| Actuator | Health и diagnostics endpoints |

Типовые endpoints при локальном запуске:

- **http://localhost:8075/actuator/health**
- **http://localhost:8075/actuator/prometheus**
- **http://localhost:8075/actuator/gateway/routes**

Доступность отдельных actuator routes зависит от текущей security-конфигурации.

## 🚀 Локальный запуск

**Требования:** JDK 21, Maven Wrapper, Redis и работающий Eureka Server. Downstream-сервисы должны быть зарегистрированы в Eureka для сквозной маршрутизации.

~~~bash
git clone https://github.com/Maru3022/API_Gateway.git
cd API_Gateway

# Собрать и протестировать
./mvnw clean verify

# Запустить
./mvnw spring-boot:run
~~~

Основные настройки подключения:

<details>
<summary><strong>Минимальные локальные параметры</strong></summary>

~~~dotenv
EUREKA_SERVER_URL=http://localhost:8761/eureka/
JWT_SECRET=generate-a-local-random-secret
REDIS_HOST=localhost
~~~

Точные ключи и значения по умолчанию проверяйте в application configuration. Для локального тестирования используйте отдельный секрет достаточной длины; не копируйте production credentials.

</details>

## 🔗 Связанные репозитории

- [Eureka Server](https://github.com/Maru3022/Eureka-server) — discovery registry.
- [Saga Orchestrator](https://github.com/Maru3022/Saga-Orchestrator) — координация распределённых операций.
- [Training Service](https://github.com/Maru3022/Training-Servive)
- [Trains Service](https://github.com/Maru3022/Trains-Service)
- [Nutrition Service](https://github.com/Maru3022/Training-Nutrition)
- [Notification Service](https://github.com/Maru3022/Training_Notification)
- [Recommendation Service](https://github.com/Maru3022/Recommendation-Service)

---

<sub>FitFlow API Gateway · Spring Cloud Gateway · JWT · Redis · Resilience4j · Eureka</sub>
