<div align="center">

# 🌐 API Gateway

**Единая HTTP-точка входа в микросервисную платформу FitFlow.**

[FitFlow overview](https://github.com/Maru3022/project-hub) · [GitHub Actions](https://github.com/Maru3022/API_Gateway/actions)

![Java 21](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Cloud Gateway](https://img.shields.io/badge/Spring%20Cloud%20Gateway-reactive-6DB33F?logo=spring)
![JWT](https://img.shields.io/badge/Auth-JWT-000000?logo=jsonwebtokens)
![Redis](https://img.shields.io/badge/Redis-rate%20limit-DC382D?logo=redis)
![Resilience4j](https://img.shields.io/badge/Resilience4j-circuit%20breaker-ff6b35)
![Kubernetes](https://img.shields.io/badge/Kubernetes-ready-326CE5?logo=kubernetes)

</div>

---

## 🚦 Роль Gateway

API Gateway принимает внешние HTTP-запросы, проверяет JWT, применяет общие фильтры, ограничивает частоту запросов и маршрутизирует трафик к сервисам через Eureka. Клиенту не нужно знать внутренние адреса отдельных контейнеров.

## 🧭 Содержание

- [Маршруты](#-маршруты)
- [Обработка запроса](#-обработка-запроса)
- [Безопасность](#-безопасность)
- [Отказоустойчивость](#-отказоустойчивость)
- [Наблюдаемость](#-наблюдаемость)
- [Запуск](#-локальный-запуск)
- [Экосистема](#-экосистема-fitflow)

## 🧭 Маршруты

| Внешний path | Eureka service | Назначение |
|---|---|---|
| `/api/v1/auth/**` | training-service | Регистрация, вход и обновление токена |
| `/api/v1/users/**`, `/api/v1/trainings/**`, `/api/v1/exercises/**` | training-service | Профиль, тренировки и каталог упражнений |
| `/api/v1/plans/**`, `/api/v1/progress/**`, `/api/v1/stats/**`, `/api/v1/calculator/**` | trains-service | Планы, логи подходов, статистика и 1RM |
| `/api/v1/tips/**`, `/api/v1/advice/**`, `/api/v1/meal-logs/**`, `/api/v1/training/**`, `/api/v1/admin/tips/**` | training-nutrition | Дневник питания, советы и nutrition API |
| `/api/v1/notifications/**` | training-notification | Уведомления |
| `/api/v1/feed/**`, `/api/v1/posts/**`, `/api/v1/social/**`, `/api/v1/search/**`, `/api/v1/media/**` | recommendation-service | Лента, публикации, социальный граф, поиск и медиа |
| `/api/v1/sagas/**` | saga-orchestrator | Управление распределёнными процессами |

Маршруты используют service discovery и балансировку по имени сервиса, а не фиксированные адреса контейнеров. Для каждой группы маршрутов применяются настроенные фильтры и circuit breaker.

## 🔄 Обработка запроса

```mermaid
flowchart TD
    Request[HTTP request] --> Correlation[Correlation ID]
    Correlation --> Logging[Structured logging]
    Logging --> JWT[JWT validation]
    JWT -->|invalid| Unauthorized[401 Unauthorized]
    JWT -->|valid or no protected token required| RateLimit[Redis rate limiter]
    RateLimit -->|limit exceeded| TooMany[429 Too Many Requests]
    RateLimit --> CB[Circuit breaker / timeout]
    CB --> Eureka[Eureka discovery]
    Eureka --> Service[Load-balanced downstream service]
    CB -->|open / timeout| Fallback[Fallback 503]
```

## 🔐 Безопасность

- **JWT HS256:** Gateway проверяет подпись и срок действия токена.
- **Без выпуска токенов:** Gateway выступает resource-server-слоем и не является сервисом выдачи токенов.
- **Идентичность пользователя:** после успешной проверки запрос получает заголовок X-User-Id для downstream-сервисов.
- **CORS:** разрешённые origins, методы и заголовки настраиваются явно.
- **Секреты:** JWT_SECRET и внутренние shared secrets передаются через защищённые переменные окружения.
- **Ошибки:** клиент получает структурированный ответ, а не внутренний stack trace.

## 🛡 Отказоустойчивость

Resilience4j настроен отдельно для маршрутов downstream-сервисов.

| Параметр | Текущее значение в конфигурации README |
|---|---:|
| Sliding window | 10 вызовов |
| Минимум вызовов для расчёта | 5 |
| Порог открытия circuit breaker | 50% |
| Open state | 10 секунд |
| Half-open probes | 3 |
| TimeLimiter | 5 секунд |

При открытой цепи или таймауте Gateway направляет запрос на fallback, который отвечает **503** с correlation ID. Это помогает изолировать отказ одного сервиса и не удерживать клиентское соединение бесконечно.

## 🚥 Rate limiting

RedisRateLimiter реализует token-bucket ограничение. Параметры можно менять конфигурацией:

- RATE_LIMITER_REPLENISH_RATE
- RATE_LIMITER_BURST_CAPACITY

В текущем README описан IP-based ключ лимитирования. Перед публичным размещением за proxy/load balancer проверьте корректность определения клиентского IP и доверенные proxy headers.

## 🔭 Наблюдаемость

- Correlation ID проходит через запрос и попадает в структурированные логи.
- Micrometer экспортирует метрики для Prometheus.
- Distributed tracing интегрируется с Micrometer Tracing / Zipkin.
- Общий error handler возвращает безопасную структурированную JSON-ошибку.

## 🧰 Технологический стек

Java 21 · Spring Boot 4.1.4 · Spring Cloud Gateway · WebFlux · Spring Security · JJWT · Redis · Eureka Client · Resilience4j · Micrometer · Prometheus · Zipkin · Docker · Kubernetes · Kustomize.

## ⚡ Локальный запуск

### Требования

- JDK 21+
- Redis
- Eureka Server
- Запущенные downstream-сервисы, зарегистрированные в Eureka

### Переменные окружения

```bash
export EUREKA_SERVER_URL=http://localhost:8761/eureka/
export JWT_SECRET=replace-with-a-random-secret-of-at-least-32-bytes
export REDIS_HOST=localhost
```

Используйте собственный случайный секрет. Не копируйте production credentials в локальную среду и не коммитьте .env.

### Сборка и запуск

```bash
./mvnw clean verify
./mvnw spring-boot:run
```

Gateway использует порт **8075**.

| Что проверить | URL |
|---|---|
| Health | http://localhost:8075/actuator/health |
| Prometheus | http://localhost:8075/actuator/prometheus |
| Routes | http://localhost:8075/actuator/gateway/routes |

### Локальный мониторинг

```bash
docker compose -f monitoring/docker-compose.monitoring.yml up -d
```

Grafana — http://localhost:3000.

### Kubernetes

Манифесты развёртывания лежат в каталоге k8s. Перед применением проверьте namespace, ConfigMap, секреты, ingress и доступность Redis/Eureka.

## 🔗 Экосистема FitFlow

| Репозиторий | Роль |
|---|---|
| [project-hub](https://github.com/Maru3022/project-hub) | Архитектура |
| [Eureka-server](https://github.com/Maru3022/Eureka-server) | Реестр сервисов |
| [Saga-Orchestrator](https://github.com/Maru3022/Saga-Orchestrator) | Распределённые процессы |
| [Training-Servive](https://github.com/Maru3022/Training-Servive) | Тренировочные кабинеты |
| [Trains-Service](https://github.com/Maru3022/Trains-Service) | Логи и прогресс |
| [Training-Nutrition](https://github.com/Maru3022/Training-Nutrition) | Питание |
| [Training_Notification](https://github.com/Maru3022/Training_Notification) | Уведомления |
| [Recommendation-Service](https://github.com/Maru3022/Recommendation-Service) | Рекомендации |
| [fitflow-local](https://github.com/Maru3022/fitflow-local) | Локальная интеграционная среда |

---

<p align="center"><sub>API Gateway · authenticate → protect → route → observe</sub></p>


## Текущая конфигурация сборки

| Параметр | Версия в текущем `main` |
|---|---|
| Java | 21 |
| Spring Boot | 4.1.4 |
| Spring Cloud | 2025.1.6 |

Источник истины для этих значений — `pom.xml` текущей ветки. Интеграционный runtime FitFlow может закреплять отдельный проверенный commit сервиса в `fitflow-local/runtime-manifest.json`; такой pin не меняет версию default branch этого репозитория.
