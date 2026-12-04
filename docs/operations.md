# Запуск и эксплуатация демонстрации кэширования

`fluent-http` — библиотека для создания HTTP-приложений, а не готовый магазин. Для проверки в репозитории есть отдельное учебное приложение: оно показывает маршруты, аннотации, Redis и управление кэшами. Данные товаров хранятся в памяти демонстрационного процесса и исчезают при его перезапуске.

Описание задания, компонентов и принципа работы: [архитектура системы кэширования](cache-architecture.md).

## Что запускается

| Сервис Compose | Назначение                                                                                                            |
| -------------- | --------------------------------------------------------------------------------------------------------------------- |
| `app`          | Java 11, реальный `WebServer` и демонстрационные HTTP-маршруты. Доступен только на `127.0.0.1:8080` компьютера.       |
| `redis`        | Redis 7.2 для кэша HTTP-ответов. Доступен приложению по имени `redis` во внутренней сети; наружу порт не опубликован. |
| `tests`        | Одноразовый Maven-контейнер профиля `test`; запускает тесты на Java 11, включая интеграцию с Redis.                   |

В `app` кэш результатов методов `products` хранится в памяти, а кэш HTTP-ответа `redis-http` — в Redis. Это разные кэши; наличие запущенного Redis само по себе не переключает все кэши на Redis. Исходный код демонстрации: `examples/cache-demo/net/codestory/http/cache/demo/CacheDemo.java`. Обычный `docker build` по-прежнему собирает сервер фреймворка без демонстрационных маршрутов.

## Запуск

Нужны работающий Docker Engine или Docker Desktop с Linux-контейнерами и Docker Compose v2. В терминале из корня репозитория:

```sh
docker compose up -d --build
docker compose ps
docker compose logs -f app
```

Первая сборка скачивает образы и Maven-зависимости. Дождитесь статуса `healthy` у `app` и `redis`. Выйти из просмотра журнала — `Ctrl+C`, контейнеры продолжат работу. Проверка сервера:

```sh
curl http://localhost:8080/health
```

Ожидаемый ответ — `ok` и HTTP 200. В Windows PowerShell используйте `curl.exe` вместо `curl` в командах ниже. Все команды предполагают запуск из корня репозитория.

Если порт занят, задайте другой **до запуска**: в PowerShell `$env:HTTP_PORT = '8081'`, в bash `export HTTP_PORT=8081`; затем выполните `docker compose up -d --build`. В примерах замените 8080 на выбранный порт.

## Показать кэш Redis и HTTP

1. Выполните один и тот же запрос дважды:

   ```sh
   curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
   curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
   ```

   Оба ответа содержат одинаковое `origin-1 language=en`. Счётчик `origin` увеличивается только при выполнении обработчика; второй ответ получен из Redis. Если до этого уже были запросы, число может быть другим, но оба ответа должны совпадать. В заголовках есть `ETag`, `Last-Modified`, `Cache-Control` и `Vary`.

2. Запросите тот же путь с `Accept-Language: ru`: значение `origin` увеличится, поскольку язык входит в ключ. Повтор с `ru` вернёт тот же ответ. Запросы с разной строкой параметров также используют разные ключи.

3. Скопируйте значение `ETag` из первого ответа целиком, включая `W/` и кавычки. Передайте его в заголовке `If-None-Match`, например (подставьте своё значение):

   ```sh
   curl -i -H 'Accept-Language: en' -H 'If-None-Match: W/"ваш-etag"' http://localhost:8080/demo/redis
   ```

   Ожидается **304 Not Modified** без тела. Значение ETag и кавычки должны совпадать с ответом сервера. В PowerShell используйте `curl.exe`.

4. `GET /demo/counters` показывает количество реальных вызовов обработчиков `redisReads` и `productReads`:

   ```sh
   curl http://localhost:8080/demo/counters
   ```

TTL кэша в демонстрации — 5 минут. По истечении TTL следующий запрос снова вызовет обработчик.

## Показать аннотации ресурсов

Изначально есть товар `123` с именем `Laptop`. Следующие команды рассчитаны на PowerShell; для Linux/macOS вместо `Invoke-RestMethod` используйте HTTP-клиент, например `curl`.

```powershell
Invoke-RestMethod http://localhost:8080/api/products/123
Invoke-RestMethod http://localhost:8080/api/products/123
Invoke-RestMethod http://localhost:8080/demo/counters
```

Первый GET вызывает метод ресурса, второй получает товар из `@Cacheable("products")`: `productReads` увеличится только один раз. `@CacheKey` выбирает `id` ключом. Измените товар:

```powershell
$product = @{ id = '123'; name = 'New Laptop' } | ConvertTo-Json
Invoke-RestMethod -Method Put -Uri http://localhost:8080/api/products/123 -ContentType 'application/json' -Body $product
Invoke-RestMethod http://localhost:8080/api/products/123
```

`@CachePut` всегда вызывает PUT-метод и обновляет запись кэша; следующий GET возвращает `New Laptop`. Добавьте товар:

```powershell
$product = @{ id = '456'; name = 'Phone' } | ConvertTo-Json
Invoke-WebRequest -Method Post -Uri http://localhost:8080/api/products -ContentType 'application/json' -Body $product
Invoke-RestMethod http://localhost:8080/api/products/456
```

POST возвращает 201, а `@CacheEvict(allEntries = true)` очищает кэш `products`; следующий GET снова обращается к хранилищу. Демонстрационное хранилище находится в памяти приложения, не в Redis.

Те же операции в bash (Linux/macOS):

```sh
curl http://localhost:8080/api/products/123
curl http://localhost:8080/api/products/123
curl http://localhost:8080/demo/counters
curl -X PUT -H 'Content-Type: application/json' -d '{"id":"123","name":"New Laptop"}' http://localhost:8080/api/products/123
curl http://localhost:8080/api/products/123
curl -i -X POST -H 'Content-Type: application/json' -d '{"id":"456","name":"Phone"}' http://localhost:8080/api/products
curl http://localhost:8080/api/products/456
```

## Статистика и очистка

Административные маршруты явно зарегистрированы и требуют заголовок `X-Admin-Token`. Локальное демонстрационное значение по умолчанию — `demo-token`:

```sh
curl -i -H "X-Admin-Token: demo-token" http://localhost:8080/admin/cache/stats
curl -i -X POST -H "X-Admin-Token: demo-token" http://localhost:8080/admin/cache/clear/redis-http
curl -i -X POST -H "X-Admin-Token: demo-token" http://localhost:8080/admin/cache/clear/products
```

Статистика содержит `hits`, `misses`, `hitRate`, `missRate` и `size` отдельно для каждого имени. После очистки следующий запрос снова вызовет обработчик. Без токена возвращается 403; при неизвестном имени кэша — 404. Можно задать `DEMO_ADMIN_TOKEN` до `docker compose up` и передавать его же в заголовке. Это учебная авторизация со статическим токеном; для реального развёртывания используйте надёжную аутентификацию и защиту доступа, не публикуйте демонстрацию в интернет.

Получить метрики кэша в PowerShell и вывести их как JSON:

```powershell
Invoke-RestMethod -Uri http://localhost:8080/admin/cache/stats -Headers @{ 'X-Admin-Token' = 'demo-token' } | ConvertTo-Json -Depth 4
```

Например, для кэша после двух обращений с одним промахом и одним попаданием ответ может выглядеть так (фактические значения зависят от предыдущих запросов):

```json
{
  "redis-http": {
    "hits": 1,
    "misses": 1,
    "hitRate": 0.5,
    "missRate": 0.5,
    "size": 1
  }
}
```
![alt text](image.png)


Это JSON-статистика административного API. Демонстрация не предоставляет отдельный HTTP endpoint Prometheus: Micrometer-адаптер в библиотеке нужно подключить к реестру метрик в собственном приложении.

## Проверка отказа Redis

```sh
docker compose stop redis
curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
docker compose start redis
curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
curl -i -H "Accept-Language: en" http://localhost:8080/demo/redis
```

Во время остановки оба запроса должны вернуть 200, а `origin` увеличиться при каждом запросе: приложение использует обработчик при недоступном кэше. В журнале будут предупреждения Redis. После восстановления первый запрос заполняет кэш, следующий повторяет его результат. Повторите последний запрос, если Redis ещё запускается. Приложение использует конечный тайм-аут соединения; сетевой отказ всё же может задержать ответ.

## Полный набор тестов и покрытие

```sh
docker compose --profile test run --rm tests
```

Команда автоматически запускает Redis и выполняет `mvn test` внутри контейнера. В конце ищите `BUILD SUCCESS`, количество тестов и `Failures: 0, Errors: 0`. Отчёт JaCoCo сохраняется на компьютере в `target/compose-test/site/jacoco/index.html`, результаты отдельных тестов — в `target/compose-test/surefire-reports/`. Часть платформенных и браузерных тестов может быть штатно пропущена; количество `Skipped` показано в итоговой строке. Тест с физической остановкой Redis требует внешней координации и в обычном прогоне пропускается; ручной сценарий отказа приведён выше.

После изменения исходного кода пересоберите образы: `docker compose build app tests` (для тестов используйте `docker compose --profile test build tests`), затем повторите команды запуска и тестирования. Maven-зависимости тестового контейнера сохраняются в Docker volume `maven-cache`.

## Управление и диагностика

```sh
docker compose ps
docker compose logs --tail=100 app
docker compose logs --tail=100 redis
docker compose restart app
docker compose down
```

`down` останавливает и удаляет контейнеры и сеть Compose, но не удаляет именованный Maven volume. Redis в этой конфигурации не имеет постоянного тома: при удалении контейнера его кэш исчезает. При перезапуске приложения исходные товары и счётчики также сбрасываются. Если сервис не запускается, проверьте журнал, свободный порт и состояние Docker; при долгой первой сборке проверьте доступ к Maven Central и Docker Hub.

## Как использовать библиотеку в своём приложении

Добавьте fluent-http в зависимости своего приложения, создайте `WebServer`, зарегистрируйте маршруты и включите политики через `routes.enableCaching(config)`, `routes.cache(pattern, name, config)` или `routes.cacheWithVary(...)`. `routes.getCacheManager()` даёт программный доступ к именованным `Cache` и статистике. Для собственного Redis зарегистрируйте `RedisCacheStore` через `CacheManager.createCache` **до** использования имени в политике; пул Jedis закрывает приложение. Caffeine и Jedis — необязательные зависимости фреймворка и должны быть добавлены вашим приложением при использовании.

Подробности ограничений сериализации, потоков, безопасности, отдельных процессов и настройки Micrometer/JMX приведены в разделах `Cache stores`, `HTTP response caching`, `Resource method annotations` и `Cache monitoring` основного [README](../README.md).
