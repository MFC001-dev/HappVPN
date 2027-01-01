# Android 1.0.15 — IPv4-only

## Реализация

Сохранён libXray 26.9.30. Windows 1.0.43 и оригинальная Android 1.0.14 не менялись: работа выполнена в отдельном каталоге android-ipv4-src. Подписки, профили, правила приложений/сайтов и старые поля настроек не стираются.

- Runtime-копия настроек всегда enableIPv6=false. Android VpnService настраивает только IPv4 gateway, DNS и маршрут 0.0.0.0/0. AF_INET6 не разрешается: не следует включать allowFamily(AF_INET6), иначе Android позволит этому семейству обходить VPN.
- DNS UseIPv4; AAAA через DNS outbound возвращает NOERROR без адресов, FakeDNS только IPv4.
- Server sockopt ForceIPv4, proxy targetStrategy ForceIPv4, direct freedom ForceIPv4. Домен без доступной A-записи не передаётся upstream для повторного удалённого разрешения с fallback на IPv6.
- DNS bootstrap для имён VPN-серверов и DoH вынесен в отдельный direct-тег до обычного DNS. Сохраняется IPv4 bootstrap/Happ metadata, разрываются DNS-петли.
- Выбранный явный IPv6-сервер и IPv6 DNS отвергаются; невыбранные IPv6-узлы остаются в подписке, но не включаются в runtime outbounds/balancer.
- Защитное IPv6-правило стоит до app/site. Если sniffer на HTTP/SOCKS входе восстанавливает имя из HTTP Host/SNI, соединение может быть переадресовано на A-запись этого имени; тест подтверждает, что upstream получает IPv4, а не IPv6. IPv6 literal без доступного имени блокируется. На Android TUN не имеет разрешённого IPv6-семейства вообще.
- Это не NAT64 и не общесистемное отключение IPv6: само VPN-приложение исключено из захвата для своих сокетов. IPv6-only сайты/серверы недоступны.
- UI показывает фиксированную IPv4-only политику вместо переключателя IPv6. Настройка старого IPv6-адреса скрыта.

## Выполненные проверки

- JVM unit tests: **115/115**, ошибок/падений нет. 13 новых IPv4-only тестов, включая legacy enableIPv6=true без изменения исходных данных; gateway/пул/DNS; ForceIPv4; bootstrap; отказ IPv6-узлов; сохранение неактивного IPv6-узла; защитный порядок; конфигурацию VpnService. Статические тесты исходника VpnService не заменяют выполнение Android API.
- **12/12** сгенерированных Kotlin ConfigBuilder конфигураций проверены официальным Linux Xray 26.9.30 b26a91d через run -test и IPv4-инвариантами. Использованы defaults, legacy IPv6 flag, FakeDNS, sites, default-direct, UID, DoH-name, sharing, CN, VMess/Trojan/SS.
- **7/7** локальных сетевых проверок тем же ядром: реальные/FakeDNS proxy и direct; отказ без A-записи; IPv6 literal без домена блокируется; IPv6 + восстановленный HTTP-домен превращается в IPv4 upstream. Каждый сценарий проверяет пустой успешный AAAA, proxy fixture проверяет IPv4-тип назначения.
- Стенд заменяет Android TUN на loopback SOCKS с тем же sniffing, VLESS upstream — локальным SOCKS с сохранёнными targetStrategy/sockopt. Настроечные правила private/default стенд подменяет для детерминированности. Android UID/process callback на нём не выполняется.
- Официальный Linux архив 26.9.30 SHA256: f851110beaff16e78d643f0ccfd9524b4a44dfd59bae3e34bb52bba378f7690e. Android AAR не заменялся.
- `adb devices -l`: подключённых устройств нет. UI/установка/VpnService на телефоне не запускались.

## Непроверенное и ограничения

Android runtime, UID lookup, фактическое распределение VPN/direct, защита от утечек и восстановление после остановки/смены сети на устройстве не проверены. Прохождение JVM, Linux-core тестов и подпись APK этого не доказывают. Не гарантируется работа IPv4-only в мобильной сети без доступного IPv4-транспорта. Чек-лист: DEVICE-TEST-1.0.15.md.

Сохраняется прежнее существенное ограничение: Fake-IP вместе с непустыми app-правилами отклоняется явно — закреплённый Android core теряет адрес, необходимый UID lookup. Автоматического отключения настройки нет. FakeDNS без app-правил поддержан. Это не полная Windows-паритетность всех режимов. Обычные site-правила зависят от доступного имени HTTP/TLS; ECH/свой DoH/кэш могут мешать.

Сборка в ограниченной среде потребовала повторов: первая попытка исчерпала Metaspace, следующая остановлена из-за давления памяти. Лимиты JVM скорректированы, Gradle instrumentation agent локально отключён; это не изменение APK runtime. Ошибка в новой тестовой fixture (обязательный ProfileType) и старое ожидание отсутствия внутреннего bootstrap direct-правила исправлены до финального прогона.

Чистые исходники не должны содержать keystore, паролей, local.properties, Gradle caches, APK/build или локальный signing runner scripts/build-local.py. Для самостоятельной сборки используется build-release.sh с прежним ключом и паролями из переменных окружения.

## Готовый APK

`HappVPN-Android-1.0.15-IPv4Only.apk`, 88 427 875 байт. `assembleRelease` — BUILD SUCCESSFUL; сырые логи и 115/115 сводка в verification/.

Package ID app.configvpn.com, versionCode 15, versionName 1.0.15, minSdk 23, targetSdk 35, arm64-v8a и armeabi-v7a.

apksigner verify: Verifies, v1/v2 true. SHA256 сертификата прежний: 9217f99f005c042c36368bef8ca2cbe6e5ad36e48b1b09cfdaee658e6ef55195. zipalign -c 4 и ZIP integrity — успешно. DEX содержит новый IPv4Only/ForceIPv4/DNS bootstrap. Обе libgojni.so и обе geodata побайтно по SHA256 совпадают с 1.0.14; sing-box/keystore в APK нет.

SHA256 APK: aefbcc8c6a0b97b47e93334d4f155e46a6675dd661a9d68f44d8b7d94c30c8dd.
MD5 APK: 87bf1542bba1f0a12a571c90c2df66ce.

Перед обновлением сохранить резервную копию данных; старую версию не удалять. Совпадение ключа/ID допускает обновление без очистки, но фактическая установка на телефоне здесь не выполнялась. Android может запретить откат на меньший versionCode: не удалять приложение ради понижения без резервной копии.
