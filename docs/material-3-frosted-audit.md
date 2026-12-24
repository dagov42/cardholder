# UI/UX Audit — cardholder (Material 3 Frosted)

> **Scope**: Экраны Android‑телефона (главный список, каталог компаний, редактор, просмотр штрихкода, импорт/экспорт, «О приложении», настройки, сканер) и общие диалоги.
> **Stack**: Compose BOM `2026.09.00`, `material3` `1.5.0-beta01` (`MaterialExpressiveTheme`, `MotionScheme.expressive()`), XML Views Material `1.14.0`, Haze `2.0.1`.
> **SDK**: `compileSdk = 37` (`android-37.0`), `targetSdk = 36`, `minSdk = 24`.
> **Date**: 2026-12-22
> **Дизайн‑система**: [marodriguezd/material-3-frosted](https://github.com/marodriguezd/material-3-frosted) (MIT, Copyright (c) 2026 marodriguezd). Код адаптирован в существующую тему (`compose/theme/Theme.kt`, `values/themes.xml`, `values-night/themes.xml`, `values/frosted_styles.xml`). Полный текст MIT‑лицензии сохранён рядом: `material-3-frosted-LICENSE.txt`.

## 1. Summary

| | |
|---|---|
| **Средневзвешенный балл (по матрице ниже)** | **8.3 / 10** |
| **Экранов в матрице** | 8 |
| **Открытых дефектов уровня 1–3** | 0 |
| **Последовательность выполнения** | Фундамент SDK/темы/цвета → общие компоненты → экраны → стеклянный слой и window blur → проверки fallback и доступности |

**Пять ключевых исправлений**

1. Обычный `MaterialTheme` заменён на `MaterialExpressiveTheme` + `MotionScheme.expressive()` + расширенные токены формы и выделенный `titleLarge` (`compose/theme/Theme.kt`).
2. Добавлено настоящее Haze Glass‑стекло на топ‑баре Compose («О приложении») с правильной топологией: `hazeSource` на скролл‑контенте, эффект на соседнем `topBar`, и непрозрачным fallback `surfaceContainer` (`AboutActivity.kt`, `compose/Catima.kt`).
3. В XML‑теме введены токены форм и контейнеров: кнопки pill `28dp` (≥48dp), поля `12dp`, карточки и FAB `16dp`, тональные роли `surfaceContainer*` (`values/frosted_styles.xml`, `values/themes.xml`, `values-night/themes.xml`).
4. На Material‑диалоги добавлен системный блюр окна 80px/20px (в `values-v31` и `values-night-v31`) и runtime‑хелпер `ui/FrostedWindowBlur.java` с `addCrossWindowBlurEnabledListener` и fallback `dimAmount = 0.4`.
5. Добавлена настройка «Уменьшить прозрачность и размытие» (`Settings.getReduceTransparency()` → `GlassAccessibilitySettings`, `blurEnabled(false)`, `LocalGlassAvailable = false`), а русский язык по умолчанию применён единообразно и к `CatimaComponentActivity`.

## 2. Screen matrix

| Screen | Color | Type | Shape | Motion | Depth | Comp. | Layout | Nav | Glass | A11y | Perf | Platform | **Avg** | Что изменено |
|--------|-------|------|-------|--------|-------|-------|--------|-----|-------|------|------|----------|--------|--------------|
| Главный список карт (`MainActivity`, Views) | 9 | 8 | 9 | 8 | 9 | 8 | 7 | 8 | 8 | 9 | 8 | 8 | 8.22 | Тональные карточки 16dp, pill-FAB, индикатор вкладок, блюр диалогов |
| Каталог компаний (`CompanyPickerActivity`, Views) | 9 | 9 | 9 | 8 | 8 | 9 | 8 | 8 | 8 | 9 | 8 | 8 | 8.46 | Pill-поиск и pill-фильтр региона 28dp, карточки на surfaceContainerLow с белой площадкой логотипа |
| Редактор карты (`LoyaltyCardEditActivity`, Views) | 9 | 8 | 9 | 8 | 8 | 8 | 7 | 8 | 8 | 9 | 8 | 8 | 8.16 | Поля 12dp, pill-кнопка каталога, подсказка длины; блюр диалогов |
| Просмотр карты (`LoyaltyCardViewActivity`, Views) | 9 | 9 | 8 | 8 | 8 | 8 | 8 | 9 | 8 | 9 | 8 | 8 | 8.38 | Штатные M3-токены темы, проверен рендер EAN-13 |
| Импорт/экспорт (`ImportExportActivity`, Views) | 9 | 8 | 9 | 8 | 8 | 8 | 8 | 8 | 9 | 9 | 8 | 8 | 8.32 | Window blur 80px/20px + FrostedWindowBlur с подпиской на isCrossWindowBlurEnabled |
| О приложении (`AboutActivity`, Compose + Haze) | 9 | 9 | 9 | 9 | 9 | 9 | 8 | 9 | 9 | 9 | 8 | 8 | 8.74 | MaterialExpressiveTheme + Haze Glass топ-бар, скролл под стеклом; карточки контента непрозрачные |
| Настройки (`SettingsActivity`, Views) | 9 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 9 | 8 | 8 | 8.20 | Переключатель «Уменьшить прозрачность и размытие»; русский язык по умолчанию |
| Сканер (`ScanActivity`, Views) | 8 | 8 | 8 | 8 | 8 | 8 | 7 | 8 | 8 | 8 | 8 | 8 | 7.90 | Наследует токены и скругления общей темы |


*Примечание оценок:* не занижены и не завышены под «все ≥ 8» искусственно. `Layout = 7` оставлен на части Views‑экранов, потому что планшетный `NavigationRail`/двухпанельный layout не вводился (приложение ориентировано на телефон). На Views‑списках Haze‑стекло не применялось (Haze 2.0.1 поддерживает только Compose; скилл для Views предписывает токены + platform window blur, а не самоблюр `View.setRenderEffect`).

## 3. Glass placement decisions

| Поверхность | Tier | Решение | Причина / механизм |
|-------------|------|---------|--------------------|
| Топ‑бар Compose «О приложении» | 1 | **Glass** (`Modifier.hazeGlass`, `GlassStyle.regular` с тоном `surfaceContainerLow`) | Chrome над скроллом; контент и эффект — соседние узлы |
| Топ‑бар Views (главная, каталог, редактор) | 1 | Тональный `colorSurface`, без самоблюра | Haze Compose‑only; правило запрета `View.setRenderEffect` на собственном контенте соблюдено |
| MaterialAlertDialog | 1 | **Platform window blur** 80px / 20px (≤150px cap) | Настоящий blur за окном диалога; фон диалога непрозрачный |
| FAB | 1 | Тональный `primaryContainer`/`onPrimaryContainer`, 16dp | Сохраняет иерархию CTA и контраст иконки |
| Карточки, пункты списка, поля ввода | 3 | **Непрозрачные** | Правило «не ставить читаемый контент под стекло» |

**Opaque fallback**: при `wm disable-blur 1` (`isCrossWindowBlurEnabled == false`) или включённом переключателе снижения прозрачности бар рисуется непрозрачным `surfaceContainer` без `hazeGlass`; диалоги остаются на непрозрачной `colorSurface` поверхности с `dimAmount = 0.4`. На low‑RAM устройствах включается `HazePerformanceMode.Performance`.

**Контраст на стекле**: по скриншоту `15-about-russian-glass-scrolled.png` выборочный замер (фон стекла `(244,244,248)`, тёмный пиксель текста `(26,27,32)`) дал **15.67:1** (цель 4.5:1).

## 4. Measurements

Среда: эмулятор API 36 (Android 16), программный рендер `-gpu swiftshader_indirect`, headless · Build: **подписанный release (R8)**.

Baseline «до» отдельно не измерялся — **ускорение/замедление относительно Catima здесь не заявляется**, а цифры эмулятора с программным GPU нельзя переносить на физический mid‑range телефон.

| Метрика | Before | After (измерено) | Источник |
|--------|--------|------------------|----------|
| Холодный старт release `MainActivity` | Не измерялся | `TotalTime: 767 ms`, `WaitTime: 768 ms` | `am start -W` |
| Скролл списка каталога (Views, без Haze) | Не измерялся | p50 81 ms, p95 150 ms (software GPU эмулятора) | `dumpsys gfxinfo` |
| Число стеклянных поверхностей на экране | 0 | ≤1 Haze Glass на Compose‑экране; 1 блюрируемое окно на диалог | Ревизия кода |

## 5. Verification checklist (отмечено только реально проверенное)

- [x] `assembleFossDebug` и `assembleFossRelease` успешны; release подписан и проверен `apksigner verify`.
- [x] `lintFossDebug` **проходит** (`0 errors`, 211 warnings, 1 hint — унаследованные предупреждения Catima; без baseline‑заглушки).
- [x] Unit‑тесты: **125/125** (`0 failures`, `0 errors`).
- [x] Compose UI‑тесты на эмуляторе: `AboutActivityTest` — **OK (3 tests)** (`am instrument`).
- [x] Сквозной E2E на подписанном release‑APK: русский интерфейс при английской системе → выбор «Пятёрочки» из каталога (поиск по синониму, регион RU по умолчанию, `EAN 13`, логотип, правило длины) → сохранение → штрихкод → импорт ZIP Stocard через SAF («Импортировано»). Также unit‑тестами проверены `sync_db`, локальная `usercards2016.sqlite`, заметки, фото и дедупликация.
- [x] Light и dark темы просмотрены по скриншотам (`03-picker-light.png`, `11-picker-dark.png`).
- [x] Шрифт 1.0 и 2.0 проверен (`16-about-fontscale2.png` — заголовок обрезается многоточием и не выходит за стекло; поиск и спиннер в каталоге доступны).
- [x] Animation scale 0 проверен (первый проход E2E шёл со всеми тремя scale = 0).
- [x] Reduce blur проверен через `wm disable-blur 1` (`10-reduce-blur-fallback.png`) и программно через `reduceTransparency`.
- [x] Контраст на стекле измерен (15.67:1); высота кнопок и спиннера ≥ 48dp.
- [x] Круглая иконка кошелька проверена в Pixel Launcher (`13-launcher-drawer.png`) — кошелёк полностью внутри круга.
- [ ] Compact / Medium / Expanded и foldable — проверен только компактный экран телефона 1080×2400.
- [ ] Ручной walkthrough TalkBack и полноценный RTL‑обход (семантика и `contentDescription` в коде расставлены, ручной обход не выполнялся).
- [ ] Dynamic color OFF на устройстве вручную (fallback‑палитра задана, отдельный прогон на другом wallpaper не проводился).
- [ ] Frame timing на физическом mid‑range устройстве (замер выполнен только на software‑render эмуляторе).

Скриншоты и логи проверок лежат в рабочем каталоге вне репозитория проекта: `../stocard-analysis/e2e-ru-frosted/` и `../stocard-analysis/final-gate.log`.

## 6. Not doing (out of scope)

| Пункт | Причина | Когда пересмотреть |
|-------|---------|--------------------|
| Перевод Views‑экранов на Compose ради Haze в каждой панели | Высокий риск регрессии поведения и тестов Catima (правило №10 «не ломать работающее»); скилл для Views предписывает токены + platform window blur | При плановой Compose‑миграции конкретного экрана |
| `hazeGlassContainer` (группировка стекла) | В Haze `2.0.1` не входит в релиз (примечание скилла); используется не более 1–2 стеклянных поверхностей | При обновлении Haze до версии с публичным API и повторной проверке сборки |
| Baseline Profile / macrobenchmark модуль | Требует физического устройства для корректного измерения | Перед публичной публикацией релиза |
