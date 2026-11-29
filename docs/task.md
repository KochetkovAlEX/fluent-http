**Проект:** [CodeStory/fluent-http](https://github.com/CodeStory/fluent-http)

Описание задачи
---------------

Необходимо реализовать полноценную систему кэширования для fluent-http веб-фреймворка с поддержкой различных бэкендов хранения, декларативным управлением через аннотации и интеграцией с существующей системой фильтров.

Функциональные требования
-------------------------

### 1\. Система аннотаций для кэширования

Реализовать следующие аннотации для декларативного управления кэшированием в ресурсных классах:

*   `@Cacheable("cacheName")` - кэшировать результат метода с указанным именем кэша
*   `@CacheEvict("cacheName")` - очистить указанный кэш после выполнения метода
*   `@CachePut("cacheName")` - обновить значение в кэше без очистки
*   `@CacheKey` - пометить параметр метода как часть ключа кэша
*   `@CacheCondition("expression")` - условное кэширование на основе SpEL-подобных выражений

### 2\. Поддержка бэкендов хранения

Реализовать интерфейс `CacheStore` и следующие реализации:

*   `InMemoryCacheStore` - кэш в памяти с поддержкой TTL (time-to-live) и LRU eviction policy
*   `CaffeineCacheStore` - интеграция с библиотекой Caffeine для продвинутого кэширования в памяти
*   `RedisCacheStore` - распределенный кэш на базе Redis для кластерных конфигураций
*   `DiskCacheStore` - дисковый кэш для больших объектов с сериализацией

### 3\. Управление кэшем через API

Добавить программный API для работы с кэшем:

*   `CacheManager` - центральный класс для управления кэшами
*   `Cache` - представление отдельного кэша с операциями get/put/evict/clear
*   `CacheConfiguration` - настройка параметров кэша (TTL, максимальный размер, политика вытеснения)
*   `CacheStatistics` - сбор статистики использования кэша (hit rate, miss rate, размер)

### 4\. Интеграция с фильтрами

Реализовать `CacheFilter`, который:

*   Перехватывает запросы и проверяет наличие кэшированного ответа
*   Кэширует ответы на основе конфигурации маршрута
*   Поддерживает кэширование с учетом vary-параметров (Accept-Encoding, User-Agent и т.д.)
*   Автоматически добавляет HTTP-заголовки Cache-Control, ETag, Last-Modified
*   Поддерживает conditional requests (If-None-Match, If-Modified-Since)

### 5\. Конфигурация через Routes

Добавить методы конфигурации в интерфейс `Routes`:

*   `routes.enableCaching(CacheConfiguration config)` - глобальное включение кэширования
*   `routes.cache(String uriPattern, String cacheName, CacheConfiguration config)` - кэширование конкретных маршрутов
*   `routes.cacheWithVary(String uriPattern, String cacheName, String... varyHeaders)` - кэширование с vary-параметрами

### 6\. Сериализация и ключи кэша

Реализовать:

*   Стратегии генерации ключей кэша (SimpleKeyGenerator, SpELKeyGenerator)
*   Поддержку различных форматов сериализации (Java Serialization, JSON, Kryo)
*   Сжатие кэшированных данных для экономии памяти (gzip, snappy)
*   Версионирование кэша для инвалидации при обновлениях

### 7\. Мониторинг и метрики

Добавить:

*   JMX MBean для мониторинга кэшей в runtime
*   REST endpoint `/admin/cache/stats` для получения статистики кэширования
*   Возможность очистки кэшей через REST API `/admin/cache/clear/{cacheName}`
*   Интеграцию с Micrometer для экспорта метрик (Prometheus, etc.)

Нефункциональные требования
---------------------------

*   Потокобезопасность всех операций с кэшем
*   Поддержка асинхронных операций с кэшем (AsyncCacheStore)
*   Graceful degradation при недоступности внешних бэкендов (Redis)
*   Минимальное влияние на производительность при отключенном кэшировании
*   Обратная совместимость с существующим кодом
*   Покрытие тестами не менее 80%

Пример использования
--------------------

```
// Конфигурация в Routes
routes.enableCaching(CacheConfiguration.builder()
    .defaultTtl(Duration.ofMinutes(10))
    .build());

routes.cache("/api/products/*", "products", CacheConfiguration.builder()
    .ttl(Duration.ofMinutes(5))
    .maxSize(1000)
    .build());

// Использование аннотаций в ресурсном классе
@Prefix("/api")
public class ProductResource {
    @Get("/products/:id")
    @Cacheable("products")
    public Product getProduct(@CacheKey String id) {
        return productRepository.find(id);
    }
    
    @Post("/products")
    @CacheEvict(value = "products", allEntries = true)
    public Payload createProduct(Product product) {
        productRepository.save(product);
        return Payload.created();
    }
    
    @Put("/products/:id")
    @CachePut("products")
    public Product updateProduct(@CacheKey String id, Product product) {
        return productRepository.update(id, product);
    }
}

// Программный доступ к кэшу
CacheManager cacheManager = routes.getCacheManager();
Cache<Product> productsCache = cacheManager.getCache("products");
productsCache.put("123", new Product("123", "Laptop"));
CacheStatistics stats = productsCache.getStatistics();

```


Структура пакетов
-----------------

Новый функционал должен быть организован в следующих пакетах:

*   `net.codestory.http.cache` - основные интерфейсы и классы
*   `net.codestory.http.cache.store` - реализации бэкендов хранения
*   `net.codestory.http.cache.annotation` - аннотации для декларативного кэширования
*   `net.codestory.http.cache.filter` - фильтры кэширования
*   `net.codestory.http.cache.key` - генераторы ключей
*   `net.codestory.http.cache.serializer` - сериализаторы
*   `net.codestory.http.cache.statistics` - статистика и метрики

Тестирование
------------

Необходимо написать:

*   Unit-тесты для всех компонентов системы кэширования
*   Integration-тесты для проверки работы с различными бэкендами
*   Performance-тесты для измерения overhead кэширования
*   Concurrent-тесты для проверки потокобезопасности