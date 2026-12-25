# nexus-repository-altlinux (Java 11)

Плагин формата `altlinux` (`apt-rpm`) для Sonatype Nexus Repository `3.67.1-01` (OSGi / Apache Karaf, Java 11) с чистой Java-генерацией метаданных `pkglist.<component>`, `pkglist.<component>.bz2` и `release`.

## Сборка

```bash
mvn clean install
```

## Установка в Nexus 3.67.1-01

Скопируйте собранный `target/nexus-repository-altlinux-3.67.1-11.jar` в каталог `deploy/` инстанса Nexus (либо подключите `src/main/feature/feature.xml` через Karaf features), затем обновите страницу Web UI с очисткой кэша (`Ctrl+F5`) и создайте репозиторий `altlinux (hosted)`.

## Основные эндпоинты

- `PUT /{arch}/RPMS.{component}/{file}.rpm` (`?rebuild=false` для отключения debounce-таймера при пакетной загрузке)
- `DELETE /{arch}/RPMS.{component}/{file}.rpm` (`?rebuild=false` для пакетного удаления; удаление через Web UI также перехватывается через `AssetDeletedEvent`)
- `POST /_rebuild` и `POST /{arch}/base/rebuild?component={component}` — синхронный пересчёт индексов
- `GET /RPM-GPG-KEY` и `GET /RPM-GPG-KEY.gpg` — бинарный OpenPGP keyring публичной части ключа (`application/pgp-keys`)
