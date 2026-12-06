# Mesh Expressive V2

Быстрый, приватный клиент Московской электронной школы и ФГИС «Моя школа» (регион МО и др.) в дизайн-системе Material Design 3 Expressive с нулевым количеством встроенных трекеров.

[![Последний релиз](https://img.shields.io/github/v/release/verysoftermen5637/Mesh-Expressive-V2?label=версия&color=2563EB)](https://github.com/verysoftermen5637/Mesh-Expressive-V2/releases/latest)
[![Платформа](https://img.shields.io/badge/Платформа-Android_8.0+-3DDC84.svg)](https://www.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF.svg)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/Jetpack_Compose-Material3_Expressive-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![Трекеры](https://img.shields.io/badge/Трекеры-0-00C853.svg)](https://github.com/verysoftermen5637/Mesh-Expressive-V2)
[![Автор](https://img.shields.io/badge/Автор-verysoftermen5637-181717.svg)](https://github.com/verysoftermen5637)
[![Лицензия](https://img.shields.io/badge/Лицензия-MIT-gray.svg)](LICENSE)

---

<p align="center">
  <img src="docs/screenshots/dashboard.png" width="19%" alt="Главный экран" />
  <img src="docs/screenshots/schedule.png" width="19%" alt="Расписание" />
  <img src="docs/screenshots/homework.png" width="19%" alt="Домашние задания" />
  <img src="docs/screenshots/marks.png" width="19%" alt="Оценки" />
  <img src="docs/screenshots/services.png" width="19%" alt="Школьные сервисы" />
</p>

---

## Функционал

### Оценки и аттестация
- Честный расчет общего и средневзвешенного GPA без скрытых скруглений API.
- Учет истекших точек в текущем среднем балле и в истории дат.
- Отображение замененных точек со звездочкой `*` и история изменений оценки в шторке урока.
- Динамический переключатель периодов (M3 Connected Buttons) с автоопределением активной четверти или семестра.
- Корректное отображение четвертной аттестации (выставленные итоговые отметки относятся к завершенному периоду).
- Поддержка нечисловых зачетов: «З» (Зачтено), «А» (Аттестован), «ОСВ» (Освобожден), «Н/А» (Не аттестован).
- Калькулятор оценок: расчет количества пятерок для достижения целевого среднего балла.

### Расписание и уроки
- Календарная сетка занятий с переключением дней недели через Connected Button Group.
- Интерактивная шторка урока с темой, кабинетом, учителем, прикрепленными тестами и шкалой успеваемости класса.
- Прикрепление фото работы к уроку прямо из шторки: выбор из галереи, съёмка с камеры или генерация реалистичного повреждённого JPEG-файла с EXIF-метаданными камеры.
- Точные секунды выставления оценок и дедлайнов.
- Автоматический расчет производственного календаря и шторка графика каникул.

### Домашние задания и ЦДЗ
- Компактный список заданий с центрированными фильтрами: «На завтра», «Все», «Невыполненные», «с ЦДЗ».
- Встроенное нативное решение тестов ЦДЗ (`uchebnik.mos.ru`, Облако знаний / Физикон) и ФГИС «Моя школа» / БЦОК для региона МО (`authedu.mosreg.ru` -> `gosuslugi.ru/edu-content` -> `academy-content.apkpro.ru` / `TestingPlayer`) прямо в приложении.
- Обход мобильного ограничения Госуслуг на смартфонах (`DESKTOP_WEBVIEW_UA`) и встроенное окно входа ЕСИА без требования установки отдельного приложения «Госуслуги Моя школа».
- Экспорт полного ЦДЗ в **PDF** (все задания, встроенные фото/схемы и скачанные аудиофайлы в `Downloads/MeshExpressive/`) с быстрой отправкой в ИИ — работает и в нативном решателе, и во встроенном браузере (Учи.ру, БЦОК, Олимпиады Взлёт).
- Загрузка решений (фото, документы) через официальный эндпоинт вложений с системным пикером файлов.

### Деанонимизация рейтинга класса
- Раскрытие анонимизированных участников школьного рейтинга путем сопоставления personId, contingentGuid и связей параллели.
- Просмотр рейтингов по отдельным школьным предметам.
- Инспектор профилей с быстрым копированием идентификаторов.

### Школьные сервисы
- Баланс карты питания «Москвёнок», лимит трат и история операций в буфете.
- Точное время прохода через турникеты и активные медицинские справки из системы ЕМИАС.
- Портфолио: дипломы, грамоты и олимпиады по категориям и этапам (от школьного до заключительного).
- Олимпиады «Взлёт» (`mo.olymponline.ru`): встроенный доступ к онлайн-турам ВсОШ и Подмосковной олимпиады школьников с копированием заданий и изображений для ИИ.
- Геймификация: витрина наград, сдача тестов за звезды и отправка подарков одноклассникам.

### Сеть, автономность и приватность
- Авторизация и бесшовное обновление сессии через OAuth 2.0 PKCE (`OAuthManager`) и Chrome Custom Tabs.
- Полнофункциональный офлайн-режим с локальным кэшированием всех ключевых данных в SessionManager.
- Полное отсутствие рекламных и трекинговых SDK: вырезаны Yandex AppMetrica, Спутник МЭШ, VK MyTracker, OK Tracer, Sentry APM и Varioqub.

---

## Архитектура и стек

- Язык: Kotlin 1.9
- UI: Jetpack Compose, Material Design 3 Expressive
- Архитектура: MVVM, unidirectional data flow (UDF), Kotlin Coroutines & StateFlow
- Сеть: Retrofit, OkHttp, Gson
- Хранилище: Защищенный локальный кэш (`EncryptedSharedPreferences` / `SessionManager`)
- Сборка: Gradle (Kotlin DSL)

---

## Сборка и установка

```bash
git clone https://github.com/verysoftermen5637/Mesh-Expressive-V2.git
cd Mesh-Expressive-V2
./gradlew assembleRelease
```

Готовый APK находится по пути:
`app/build/outputs/apk/release/app-release.apk` или в разделе [Releases](https://github.com/verysoftermen5637/Mesh-Expressive-V2/releases/latest).
