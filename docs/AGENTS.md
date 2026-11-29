# AGENTS.md — CodeStory/fluent-http (Caching Subsystem)

## 1. Environment & Tooling
- **OS:** Linux (или WSL2 Ubuntu). Используй POSIX-команды (bash).
- **Build system:** Apache Maven (`pom.xml` в корне проекта).
- **Java:** Перед началом работы проверь `java -version` и `<maven.compiler.source>` / `<maven.compiler.target>` в `pom.xml` — весь новый код должен строго соответствовать версии Java проекта.
- **Containers:** Docker доступен локально. Используй Docker / Testcontainers для интеграционных тестов `RedisCacheStore`.

## 2. Build & Test Commands
- Сборка без тестов: `mvn test-compile`
- Полный прогон тестов: `mvn test`
- Запуск одного тестового класса: `mvn test -Dtest=ClassName`
- Запуск одного теста: `mvn test -Dtest=ClassName#methodName`
- Проверка покрытия (если подключён JaCoCo): `mvn test jacoco:report` (отчёт в `target/site/jacoco/index.html`)
- Проверка зависимостей и упаковки: `mvn package -DskipTests`

> **Правило:** Не считай задачу выполненной, пока `mvn test` не пройдёт полностью зелёным (включая все существующие тесты репозитория).

## 3. Repository & Target Package Structure
`fluent-http` — легковесный веб-фреймворк поверх SimpleFramework HTTP с маршрутизацией через `Routes`, фильтрами (`net.codestory.http.filters`), ресурсными классами (`@Prefix`, `@Get`, `@Post`, `@Put`) и сериализацией через Jackson.

Весь новый код системы кэширования размещай строго в следующих пакетах:
- `net.codestory.http.cache` — `Cache`, `CacheManager`, `CacheConfiguration`, `CacheStatistics`, `AsyncCacheStore`, базовые исключения и интерфейсы.
- `net.codestory.http.cache.store` — `CacheStore`, `InMemoryCacheStore`, `CaffeineCacheStore`, `RedisCacheStore`, `DiskCacheStore`.
- `net.codestory.http.cache.annotation` — `@Cacheable`, `@CacheEvict`, `@CachePut`, `@CacheKey`, `@CacheCondition` и обработчик аннотаций.
- `net.codestory.http.cache.filter` — `CacheFilter` (поддержка `Vary`, `Cache-Control`, `ETag`, `Last-Modified`, `If-None-Match`, `If-Modified-Since`).
- `net.codestory.http.cache.key` — `KeyGenerator`, `SimpleKeyGenerator`, `SpELKeyGenerator`.
- `net.codestory.http.cache.serializer` — сериализаторы (`Java`, `JSON`, `Kryo`), сжатие (`gzip`, `snappy`), версионирование кэша.
- `net.codestory.http.cache.statistics` — сбор метрик, JMX MBean, интеграция с Micrometer, admin endpoints (`/admin/cache/stats`, `/admin/cache/clear/{cacheName}`).

Точки интеграции с существующим кодом:
- Интерфейс `Routes` и его реализации (`enableCaching`, `cache`, `cacheWithVary`, `getCacheManager`).
- Пайплайн фильтров и механизм вызова методов ресурсных классов (для аннотаций).

## 4. Coding Guidelines & Architecture Rules
- **Обратная совместимость:** Не ломай публичные сигнатуры существующих классов `fluent-http`. Методы в `Routes` добавляй с сохранением совместимости (например, `default`-методы или корректная реализация во всех классах-наследниках).
- **Минимальный overhead:** Если кэширование не включено, запросы не должны создавать лишних аллокаций и проходить через тяжёлые вычисления.
- **Потокобезопасность:** Все операции `CacheStore`, `CacheManager`, `CacheStatistics` и `InMemoryCacheStore` (TTL + LRU) должны быть thread-safe без гонок данных.
- **Graceful degradation:** При недоступности внешнего бэкенда (например, Redis) запросы не должны падать с 500 — логируй ошибку и выполняй fallback к исходному обработчику (cache miss).
- **Зависимости в `pom.xml`:** Перед добавлением библиотек (Caffeine, Jedis/Lettuce, Kryo, Snappy, Micrometer) проверяй совместимость с версией Java проекта. Делай внешние бэкенды по возможности `<optional>true</optional>` или аккуратно изолированными, чтобы не раздувать базовый фреймворк.
- **Документирование:** Пиши краткий Javadoc для всех публичных интерфейсов, аннотаций, методов `Routes` и билдеров конфигурации. Комментируй нетривиальную многопоточную логику (например, eviction/TTL).

## 5. Testing Guidelines
- Используй тот же тестовый стек, что уже применяется в проекте (проверь `pom.xml`: JUnit, AssertJ, Mockito и т.д.).
- Для каждого нового модуля пиши:
  1. **Unit-тесты** (граничные случаи: TTL expiration, LRU eviction, null-значения, SpEL-условия, ошибки сериализации).
  2. **Concurrent-тесты** (`ExecutorService` + `CountDownLatch`) для проверки потокобезопасности.
  3. **Integration-тесты**: запуск реального `WebServer` на случайном порту и выполнение HTTP-запросов (проверка `ETag`, `304 Not Modified`, `Vary`, `/admin/cache/*`, аннотаций на ресурсах); для `RedisCacheStore` — через Docker/Testcontainers (с автоматическим skip или fallback-проверкой, если Docker недоступен, но с явным предупреждением).
  4. **Performance-тест** на overhead при отключённом и включённом кэшировании.
- Целевое покрытие нового кода — **не менее 80%**.

## 6. Agent Working Protocol
- Перед правкой существующих файлов изучи, как устроены `Routes`, `Filter` и вызов ресурсных классов в текущем репозитории.
- Не вноси правки вне рамок текущего этапа задачи.
- Если тест падает, сначала проанализируй стектрейс и причину, не «подгоняй» ассерты под баг.
- По завершении каждого этапа выводи список изменённых файлов и результат `mvn test`.