# UI/UX Audit — cardholder (Material 3 Frosted), актуальный билд

> **Scope**: Android‑приложение `cardholder` (`app`), все основные экраны и новые поверхности после предыдущего аудита от 22.12.2026: главная с нижним островком и вкладками категорий, inline‑поиск, лист «Добавление карты», редактор карты с выпадающим списком категории, экран «Категории» и строки категорий, каталог компаний, системные Material‑диалоги с window blur и `FrostedWindowBlur`, настройки (включая «Регион магазинов» и «Уменьшить прозрачность и размытие»), Compose‑экран «О приложении» (Haze Glass), просмотр карты. Wear OS и виджет вынесены в «Not doing».
> **Stack detected**: смешанный Views Material Components `1.14.0` + Compose (`BOM 2026.09.00`, `material3 1.5.0-beta01` с `MaterialExpressiveTheme` + `MotionScheme.expressive()`), Haze `2.0.1`, `compileSdk = 37`, `targetSdk = 36`, `minSdk = 24`.
> **Date**: 2026-12-23
> **Auditor**: Kimi Code (применён `material-3-frosted` из `github.com/marodriguezd/material-3-frosted`, свежий `git clone --depth 1`, запущен `scripts/scan_ui.py` и `references/audit-rubric.md`; скилл не зарегистрирован в системном каталоге Skill, поэтому его инструкции выполнены напрямую по файлам репозитория).
> **Способ проверки**: чтение тем/стилей/кода + сканер скилла + живые замеры на эмуляторе `emulator-5554` (API 36, 1080×2400, 420 dpi, рендер `-gpu swiftshader_indirect`) на **подписанном release APK** (`sha256 d99096c5…`). Все изменённые во время тестов настройки эмулятора (`font_scale`, ночной режим, `accessibility_enabled`) возвращены к исходным значениям (`1.0`, `Night mode: no`, `accessibility_enabled=0`).

---

## 1. Summary

| | |
|---|---|
| **Overall score (взвешенный по весам рубрики, 9 экранов)** | **7.74 / 10** |
| **Экранов/поверхностей в матрице** | **9** |
| **Экранов на строгой планке скилла «каждое измерение ≥ 8»** | **3 из 9** («Каталог компаний», «О приложении» и «Просмотр карты») |
| **Critical defects (оценка 1–3, сломано)** | **0** |
| **Warnings / реальные разрывы (оценка 4–6)** | **4 корневых дефекта (6 отдельных проблем A11y/Color/Layout)** |
| **Estimated effort** | **M — 1.5–2.5 человеко‑дня** на закрытие дефектов 4–6 и подтягивание ключевых измерений до ≥ 8 |
| **Recommended sequence** | Сначала фиксы доступности/контраста/Reduce blur и багов шрифта 200% (без редизайна) → роли контейнеров/типографии/тени островка → навигационные метки/состояние активного пункта (по решению владельца) → повторная проверка Phase 4 |

**Пять самых влиятельных дефектов**

| # | Дефект | Где | Влияние (замер/доказательство) | Fix |
|---|--------|-----|-------------------------------|-----|
| 1 | Переключатель «Уменьшить прозрачность и размытие» **не отключает блюр диалогов Views** | `res/values-v31/themes.xml:7-9`, `res/values-night-v31/themes.xml:7-9`, `ui/FrostedWindowBlur.java:58`, `preferences/Settings.java:105` | На устройстве при переключателе **ON (`checked=true`)** у диалога помощи в `dumpsys window` остаются `blurBehindRadius=20` и флаг `BLUR_BEHIND`. Настройка читается только Compose‑темой (`compose/theme/Theme.kt:131`). Нарушены правило №2 скилла и `glass-effects.md §6` | В `FrostedWindowBlur` проверять `Settings.getReduceTransparency()` (и подписываться на изменение настройки), ставить blur 0 и `dimAmount=0.4`; для диалогов без хелпера добавить общий `Dialog`‑обёртку/хук или не задавать безусловный blur в `values-v31` |
| 2 | Непрозрачная палитра бейджей категорий вне токенов и с провалом контраста букв | `company/StoreCategory.java:43-58` (`#FFF9A825` на `:54`), `res/layout/item_category_row.xml:29`, `res/drawable/category_badge_bg.xml` | Замер WCAG белой буквы: «Развлечения и хобби» `#FFF9A825` = **1.97:1** (провал даже 3:1), «Кафе» = **3.08:1**, «Детские» = **3.76:1**, «Спорт» = **4.32:1** (< 4.5:1). Цвета захардкожены hex, не семантические роли | Использовать токены `colorPrimaryContainer`/`onPrimaryContainer` (или вычислять цвет бейджа через тон `T` палитры с гарантией `onX` ≥ 4.5:1); белую букву заменить на `?attr/colorOnPrimary`/`onPrimaryContainer` |
| 3 | Крупный шрифт 200% ломает вкладки и кнопку в редакторе | `res/layout/loyalty_card_edit_activity.xml:31` (`tabs`), `:191-205` (`enterButton`, `scanImageCodeButton`, `textSize="14sp"`) | Скриншот `font200_editor.png`: вкладка «Параметры» обрезана в «Парамет» с обрезанной нижней половиной «ы»; кнопка рвётся в «Сканирова / ть» без переноса по слогам | `TabLayout` `tabMode="auto"`/`maxLines=1`+адаптивная ширина или `app:tabTextAppearance` с масштабированием и достаточной высотой; кнопки в `flexbox`/`Flow` с min‑шириной либо полноширинная строка на узких экранах при крупном шрифте |
| 4 | Декоративный бейдж озвучивается TalkBack отдельно от названия, строка без роли кнопки | `res/layout/item_category_row.xml:24-31`, `ManageGroupsActivity.kt` (`CategoryAdapter`) | `categoryBadge` — `TextView` с текстом буквы и без `importantForAccessibility="no"`, родительский `LinearLayout` с `setOnClickListener` не получает роль кнопки | `android:importantForAccessibility="no"` + `android:contentDescription="@null"` на бейдж; на строке `android:focusable="true"`, `android:clickable="true"` и contentDescription с названием и счётчиком либо M3 `ListItem` |
| 5 | Нижний островок иконочный без видимых меток и без состояния текущего раздела | `res/layout/main_activity.xml:115` (`bottomIsland`), `ManageGroupsActivity.kt` (тот же островок) | Правило №1 скилла №6 «Labels stay» и рубрика Navigation («The current destination is always visible») → Navigation = **6** на главной. На экране «Категории» тот же `+` имеет другое действие (добавить карту вместо группы), в баре не видно текущего раздела | Осознанный компромисс под запрошенный пользователем макет stackd (задокументирован в «Not doing» как принятое пользователем исключение либо добавить длинное нажатие‑tooltip / подписи при масштабе ≥1.5 и индикатор активного раздела) |

---

## 2. Screen matrix

Веса рубрики (`audit-rubric.md`): Color 1.0, Type 1.0, Shape 0.75, Motion 0.75, Depth 0.75, Comp. 1.5, Layout 1.25, Nav 1.25, Glass 0.75, A11y 1.5, Perf 1.0, Platform 1.0. Средние ниже — взвешенные.

| Screen | Color | Type | Shape | Motion | Depth | Comp. | Layout | Nav | Glass | A11y | Perf | Platform | **Avg (w)** | Action |
|--------|-------|------|-------|--------|-------|-------|--------|-----|-------|------|------|----------|-------------|--------|
| Главная «Карты» (`MainActivity`) | 8 | 8 | 9 | 8 | 7 | 7 | 7 | 6 | 8 | 8 | 8 | 8 | **7.58** | Fix warnings |
| Лист «Добавление карты» (`BottomSheetDialog`) | 7 | 8 | 9 | 7 | 7 | 7 | 8 | 7 | 8 | 8 | 9 | 8 | **7.72** | Minor polish |
| Редактор карты (`LoyaltyCardEditActivity`) | 8 | 7 | 8 | 8 | 8 | 8 | 6 | 8 | 7 | 5 | 8 | 8 | **7.30** | Fix warnings |
| Экран «Категории» (`ManageGroupsActivity`) | 6 | 7 | 9 | 7 | 7 | 7 | 8 | 7 | 8 | 5 | 8 | 8 | **7.12** | Fix warnings |
| Каталог компаний (`CompanyPickerActivity`) | 8 | 8 | 9 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | **8.06** | Pass (bar ≥ 8) |
| Диалоги / window blur / Reduce transparency | 7 | 8 | 8 | 7 | 7 | 8 | 8 | 8 | 5 | 5 | 7 | 8 | **7.18** | Fix warnings |
| Настройки (`SettingsActivity`) | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 7 | 8 | 8 | 8 | **7.94** | Minor polish |
| «О приложении» (`AboutActivity`, Compose + Haze) | 9 | 9 | 9 | 9 | 9 | 9 | 8 | 9 | 9 | 9 | 8 | 8 | **8.74** | Pass (эталон) |
| Просмотр карты (`LoyaltyCardViewActivity`) | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | 8 | **8.00** | Pass (bar ≥ 8) |

Легенда рубрики: 9–10 compliant · 7–8 minor · 4–6 real gap · 1–3 broken · N/A excluded. Планка скилла — **все измерения ≥ 8**: ей сейчас соответствуют **3 из 9 поверхностей** — «Каталог компаний» (8.06), «О приложении» (8.74) и «Просмотр карты» (8.00).

---

## 3. Critical issues (score 1–3)

**Нет (0).** Блокирующих поломок, неработающей навигации или нечитаемых экранов целиком не найдено.

---

## 4. Warnings (score 4–6)

| # | Где | Dimension (оценка) | Проблема | Рекомендация | Effort |
|---|-----|--------------------|----------|--------------|--------|
| W1 | `res/values-v31/themes.xml:7-9`, `res/values-night-v31/themes.xml:7-9`, `ui/FrostedWindowBlur.java:58`, `preferences/Settings.java:105` | Glass 5 / A11y 5 | Reduce transparency игнорируется диалогами: блюр окна задаётся XML‑темой 80px/20px и хелпером без чтения настройки. Замерено на устройстве при `checked=true` | Читать `Settings.getReduceTransparency()` в `FrostedWindowBlur` (и отключать blur/flag), убрать безусловный XML‑блюр либо переопределять его в runtime‑хуке всех `AlertDialog` | S |
| W2 | `company/StoreCategory.java:43-58`, `res/drawable/category_badge_bg.xml` | Color 6 / A11y 5 | Захардкоженные hex‑фоны бейджей + белый текст: 1.97:1 (провал < 3:1) и ещё 3 цвета < 4.5:1 | Токены `colorScheme` (`primaryContainer`/`onPrimaryContainer` или адаптированная палитра с проверенным `onColor` ≥ 4.5:1); не хранить сырые hex вне темы | S |
| W3 | `res/layout/item_category_row.xml:24-31` | A11y 5 | Буква бейджа (`TextView` с текстом `label.take(1)`) не помечена декоративной — TalkBack читает отдельную букву перед названием категории | `android:importantForAccessibility="no"` и `android:contentDescription="@null"` на `categoryBadge` | S |
| W4 | `res/layout/loyalty_card_edit_activity.xml:31, 191-205` | Layout 6 / A11y 5 | При `font_scale=2.0` вкладка «Параметры» обрезается по вертикали/ширине, кнопка «Сканировать» переносится внутри слова | Адаптивные вкладки/однострочный текст без фиксированного урезанного height и перенос строк кнопок только между словами (`Flow`/`wrap_content` с `minWidth`) | S–M |
| W5 | `res/layout/main_activity.xml:115` | Nav 6 (на главной) | Иконочный островок без видимых подписей и без отображения текущего раздела | По желанию владельца: подписи под иконками / `selected` состояние активной вкладки / tooltip по долгому тапу. Сейчас оформлено как принятое исключение (§10) | M |

---

## 5. Passing и мелкие отклонения (score 7–8, проверено что уже хорошо)

**Что уже соответствует и не надо ломать:**
- **Стек правильный, MD2 не используется**: `Theme.Material3.Light.NoActionBar` / `Dark` (`res/values/themes.xml`, `values-night/themes.xml`), `EdgeToEdge.enable(this)` и прозрачный статус‑бар в `CatimaAppCompatActivity.java:28,41`, `android:enableOnBackInvokedCallback="true"` (`AndroidManifest.xml:37`), predictive back через `OnBackPressedDispatcher` на всех новых экранах.
- **Compose‑слой настоящий**: `MaterialExpressiveTheme` + `MotionScheme.expressive()` + Haze 2.0.1 на «О приложении» с `hazeSource` на контенте и эффектом на соседнем баре (не самоблюр, правильная топология §3 `glass-effects.md`), opaque fallback `rememberGlassAvailable`, `GlassAccessibilitySettings` и `MotionScheme` — эталон в проекте (8.74).
- **Правило размещения стекла соблюдено на формах и списках**: карточки, строки категорий, текстовые поля, формы редактора и тело листа добавления **непрозрачные** (`colorSurfaceContainerLow`/`colorSurface`) — стекла под читаемым контентом нет (Tier 3 соблюдён).
- **Window blur диалогов реальный и красивый**: платформенный механизм D (не `setRenderEffect` на собственном контенте): 80px background blur, 20px blur behind, cap 150px, подписка на `addCrossWindowBlurEnabledListener` с отпиской при dismiss и увеличением dim до 0.4 при системном отключении (`FrostedWindowBlur.java`). Скриншот `light_help_dialog_blur.png` подтверждает отличную глубину и читаемость диалога.
- **Тач‑таргеты и тексты** (живой замер на устройстве при 420 dpi): нижний бар 56.0 / 52.2 / 56.0 dp, иконки тулбара 48.4 dp, строки листа добавления 56.0 dp, строки категорий ≥ 64 dp — **все ≥ 48 dp**. Контраст текста на строках категорий: заголовок **15.58:1**, вторичный счётчик **8.50:1**.
- **Все icon‑only кнопки нового бара имеют `contentDescription`** (`drawer_open_description`, `action_add`, `action_search`), декоративные иконки в листе добавления и строках имеют `contentDescription="@null"`.
- **Поведение при font_scale 2.0 вне редактора**: нижний островок не клиппится, строки листа добавления растут до 98.7 dp и переносят текст полностью внутри экрана (скриншот `font200_add_sheet.png`), строки категорий растут без обрезки названий и счётчиков (`font200_categories_badge.png`).

**Мелкие отклонения 7–8 (зафиксированы, не критичны):**
1. **Лист добавления**: фон `bottom_sheet_rounded_bg.xml:8` использует `?attr/colorSurface`, а вложенная карточка — `colorSurfaceContainerLow`; по токенам M3 контейнер модального листа — `colorSurfaceContainerLow`, а оверлейным слоям рубрика советует `surfaceContainerHigh*`. Разница тонов сейчас обратная («светлый лист — чуть темнее вложенная карточка» в light / тёмный лист — светлее карточка в dark выглядит хорошо, но от стандартного роля отступает).
2. **Глубина нижнего островка**: одновременно тон `colorSurfaceContainerLow`, обводка `outlineVariant` 1dp и тень `elevation=8dp` (`main_activity.xml:121`, `bottom_island_bg.xml`) — рубрика предпочитает тональную высоту без лишней обводки; тень оправдана плавающим островком над карточками, поэтому балл Depth = 7.
3. **Типографика**: сырые `textSize` в `inlineSearchView` (`16sp` в `main_activity.xml:79`), строках категорий (`17sp`/`16sp`/`13sp`) и кнопках редактора (`14sp`) вместо `?attr/textAppearanceBody*` / `textAppearanceTitle*`. Размеры кеглей не ниже 11sp — основное требование соблюдено.
4. **Компоненты Views**: строки категорий и листа — `LinearLayout` с `setOnClickListener` внутри карточки вместо `ListItem`‑компонента/кнопки; inline‑поиск собран вручную из `MaterialCardView` + `AppCompatEditText` (`main_activity.xml:47`), поэтому у поиска нет полного набора состояний M3 `SearchBar`. Зато ripple `?android:attr/selectableItemBackground` есть.
5. **Подсказка поиска (hint)**: замер контраста пикселей текста hint «Поиск» в пустом поле дал **3.67:1** (стандартный `colorHint` с альфой темы); введённый текст даёт высокий контраст. По строгой цифре 4.5:1 подсказку можно сделать явным `?attr/colorOnSurfaceVariant` без прозрачности.
6. **Контейнерные токены < API 31**: в `themes.xml` задан `colorSurface` = `@color/md_theme_light_surface` (`#FCFCFC` нейтральный), а `colorSurfaceContainer*` явно не заданы (на API 31+ перекрываются `DynamicColors.applyToActivityIfAvailable` в `Utils.patchColors`, на `<31` остаются дефолтные Material3‑базовые фиолетовые контейнеры рядом с нейтральной поверхностью и кастомным primary). Минорный риск оттенков только на Android 11 и ниже.
7. **Адаптивность**: фиксированный нижний островок и 2‑колоночная сетка карточек без `NavigationSuiteScaffold` / window size classes — сканер выдал предупреждение `No adaptive navigation or window size handling`. Для телефонного приложения Layout = 7 (на планшете/foldable островок остаётся телефонного размера по центру, функционально пригоден).
8. **Platform**: `compileSdk = 37`, `targetSdk = 36` (пин скилла — `targetSdk = 37`), `minSdk = 24`. Планшет/складные размеры Compact/Medium/Expanded отдельно не тестировались.

---

## 6. Workstreams (Phase 2 — план по зависимости, без кода в этом аудите)

| # | Workstream | Files | Depends on | Risk | Acceptance criterion | Effort |
|---|------------|-------|------------|------|----------------------|--------|
| 1 | Доступность и токены цвета бейджей, декоративность, `ListItem`/`focusable` | `StoreCategory.java`, `item_category_row.xml`, `ManageGroupsActivity.kt` | — | Низкий | Контраст каждой пары цвет буквы/фон ≥ 4.5:1 (и в light, и в dark); TalkBack не читает букву бейджа; строка — одно фокусируемое действие | S |
| 2 | Reduce transparency для window blur и единый хук диалогов | `FrostedWindowBlur.java`, `values(-night)-v31/themes.xml` | — | Средний (тема диалогов) | При включённом `pref_reduce_transparency` в `dumpsys window` нет `BLUR_BEHIND`/blurRadius у всех диалогов, `dimAmount=0.4`, фон непрозрачный; настройка сохраняется | S |
| 3 | Крупный шрифт редактора (font_scale 2.0) | `loyalty_card_edit_activity.xml`, стили `TabLayout`/`OutlinedButton` | — | Средний | На скриншоте при `font_scale=2.0` «Параметры» читается целиком без обрезки, «Сканировать» не рвётся внутри слова | S–M |
| 4 | Токены контейнеров/глубины и типографии (мелочи 7→8–9) | `bottom_sheet_rounded_bg.xml`, `bottom_island_bg.xml`, `frosted_styles.xml`, `item_category_row.xml`, `themes.xml` (<31 surfaceContainer*) | 1–3 | Низкий | Стандартный контейнер листа `surfaceContainerLow`, согласованные `textAppearance` вместо сырых sp, устранён разрыв фиолетовых контейнеров на API<31 | S |
| 5 | Навигация островка (опционально по решению пользователя) | `main_activity.xml`, `ManageGroupsActivity.kt` | 1–4 | Низкий | Либо подписи/выбранный пункт, либо письменное подтверждение пользователя, что иконочный бар остаётся исключением | M |
| 6 | Повторная верификация Phase 4 и сборка release | Gradle + эмулятор + физический телефон | 1–5 | Низкий | `./gradlew assembleFossRelease testFossDebugUnitTest lintFossDebug` зелёные; скриншоты light/dark/font2.0/reduce blur; все целевые экраны ≥ 8 | S–M |

---

## 7. Glass placement decisions

| Поверхность | Tier по скиллу | Что сейчас в приложении | Оценка решения |
|-------------|----------------|--------------------------|----------------|
| Топ‑бар Compose «О приложении» | 1 (chrome) | **Haze Glass** (`hazeGlass`, `GlassStyle` с тинтом `surfaceContainerLow`/`surfaceContainer`) над `hazeSource` контентом, opaque fallback при недоступном блюре | **Верно (эталон)** |
| Топ‑бары Views (`MaterialToolbar` на главной, категориях, каталоге, редакторе) | 1 | Тональный непрозрачный `colorSurface` + `colorSurfaceContainerLow` бары без самоблюра `View` | **Верно для Views**: Haze 2.0.1 Compose‑only, запрет на `setRenderEffect` собственного контента соблюдён; скилл §5 для Views рекомендует токены MD3 + window blur |
| Плавающий нижний островок | 1 (navigation chrome) | Пилюля `colorSurfaceContainerLow` (непрозрачная) с обводкой и тенью 8dp | **Допустимо как Views chrome fallback**; если хочется фирменный frosted blur под плавающим баром — на Views безопаснее не делать самоблюр View, а использовать тональную поверхность (уже сделано) |
| Платформенный блюр `MaterialAlertDialog` | Механизм D (window blur) | 80px / 20px за окном, тело диалога непрозрачное, fallback dim 0.4 при системном disable | **Технически верно, но сломан веткой Reduce transparency** (W1) |
| Лист «Добавление карты» | 1 (шапка/scrim), тело Tier 3 | Тело листа непрозрачное, блюра листа нет, скрим обычный | **Правило «тело листа не под стеклом» соблюдено**; стеклянная шапка опциональна и не обязательна |
| Карточки карт, строки категорий, строки компаний, поля ввода (`TextInputLayout`), поисковая строка | 3 (никогда не glass) | Все непрозрачные на токенах поверхностей | **Полное соответствие Tier 3** |
| Скрим/диалог поверх контента | Механизм D допустим для диалогов; сплошные скримы — `scrim` | Dim 0.14 при блюре / 0.4 без блюра, лист `BottomSheetDialog` — стандартный M3 scrim | Допустимо; проверить контраст за скримом не требуется |

**Opaque fallback сейчас**: системное отключение блюра (`isCrossWindowBlurEnabled == false`, включая системный «Reduce blur effects» Android 16+/батарейный режим) обрабатывается в `FrostedWindowBlur` (blur 0, `dimAmount=0.4`, непрозрачный фон `colorSurface`). А вот **внутриприложенный** переключатель Reduce transparency на window blur **не действует** (дефект W1), хотя на Compose `AboutActivity` работает корректно.

**Контраст на стекле / поверхностях**:
- Замеренные на скриншотах пиксельные контрасты: заголовок категории на `surfaceContainerLow` = **15.58:1**, счётчик на `surfaceContainerLow` = **8.50:1**, текст помощи на светлом диалоге с блюром — высокий (непрозрачный фон, тёмный текст; предыдущий замер пары даёт ~15:1).
- Провалы контраста: буква бейджа «Развлечения» на жёлтом = **1.97:1**; hint пустого поиска = **3.67:1** (минорное).

---

## 8. Measurements и сканер скилла

### 8.1 Сканер `scripts/scan_ui.py` (перепроверено вручную по указанным строкам)

Сканер: **0 critical · 4 warnings · 3 notes**. Ручная перепроверка каждого хита:

- `Icons without contentDescription`:
  - `ListWidget.kt:110` — **ложный хит**: это `RemoteViews`‑метод `setImageViewIcon` виджета на рабочем столе, не Compose `Icon`.
  - `ScanActivity.kt:302,307` — **ложный хит**: это `MenuItem.setIcon(...)` в тулбаре фонарика; у `MenuItem` есть текстовый `title` (`turn_flashlight_on/off`).
  - Wear‑сервисы (`BluetoothPairingNotificationManager.kt`, `BluetoothServerService.kt`) — уведомления Wear‑часов с `Icon`, вне телефонного UI (в «Not doing»).
- `Raw font sizes`: `compose/theme/Theme.kt:72` (`fontSize = 22.sp`) — **не дефект**: это определение роли `titleLarge` emphasized (22sp — ровно токен скилла §7). Второй хит 11sp — Wear OS.
- `Alpha-blended pseudo-surfaces` (`wear/.../CardListScreen.kt:117`) — только Wear‑модуль, вне телефонного scope.
- `No adaptive navigation or window size handling` — **истинный хит** для Views‑телефонного приложения (Layout = 7, см. §5 п.7).
- `No baseline profile module` — **истинная заметка** Perf: модуль `:baselineprofile` отсутствует (оставлено в план «Not doing» с пояснением риска/цены).
- Сканер также не видит XML‑строки в наших новых `item_category_row.xml` (проверены вручную: бейдж без `importantForAccessibility="no"` и hex‑контрасты).

### 8.2 Живые замеры на устройстве

Среда: эмулятор `emulator-5554`, Android API 36, 1080×2400, плотность 420 dpi (`scale = 2.625`), рендер **SwiftShader (программный GPU)**. Сборка: **подписанный release (`com.cardholder.app`)**.

| Метрика | Замер | Цель скилла | Источник / оговорка |
|--------|-------|-------------|---------------------|
| Touch target островка (меню / + / линза) | **56.0 / 52.2 / 56.0 dp** | ≥ 48 dp | Bounds в `uiautomator` ÷ 2.625 |
| Touch target иконок тулбара (отображение / сортировка / категории) | **48.4 / 48.4 / 48.4 dp** | ≥ 48 dp | Bounds `uiautomator` |
| Высота строк листа добавления (1.0 шрифт) | **56.0 dp** (4 из 4) | ≥ 48 dp | Bounds `uiautomator` |
| Высота строк листа при font_scale 2.0 | **98.7 dp** (текст не обрезан, все строки `bottom ≤ 2400`) | без клиппинга при 2.0 | Скриншот `font200_add_sheet.png` |
| Font_scale 2.0 на нижнем островке и строках категорий | Не клиппится; строки категорий растут и переносят текст | ≥ 8 по A11y | Скриншоты `font200_main.png`, `font200_categories_badge.png` |
| Font_scale 2.0 в редакторе | Вкладка «Параметры» обрезана; «Сканировать» → «Сканирова / ть» | Не обрезается | Скриншот `font200_editor.png` (дефект W4) |
| Reduce transparency (in‑app) на window blur диалога | Переключатель ON → `blurBehindRadius=20`, флаг `BLUR_BEHIND` присутствует | Блюр отключён / opaque fallback | `dumpsys window` и `switch.checked=true` (дефект W1) |
| Холодный старт MainActivity (release, эмулятор) | `TotalTime` = **1291 / 1151 / 1196 ms** (медиана ~1196 ms) | Зафиксировать baseline | `am start -W` (3 прогона) |
| Jank при скролле после `gfxinfo reset` (эмулятор SwiftShader) | `50th = 97 ms`, `95th = 125 ms`, `Janky = 43/50 (86%)` — **не применимо к физическому телефону** | < 5% на mid‑range | `dumpsys gfxinfo` на программном GPU даёт непоказательно высокие времена; **нужен прогон на физическом телефоне** |
| Контраст текста: название/счётчик категории | **15.58:1** / **8.50:1** | ≥ 4.5:1 | Пиксельный анализ скриншота (WCAG relative luminance) |
| Контраст буквы бейджей категорий (расчёт по точным hex WCAG) | 1.97:1 (жёлтый), 3.08:1 (оранжевый), 3.76:1 (розовый), 4.32:1 (бирюзовый); остальные 10 из 14 ≥ 4.5:1 | ≥ 4.5:1 | WCAG contrast по `StoreCategory.COLORS` и `#FFFFFF` |

---

## 9. Verification checklist (честная отметка фактически проверенного)

- [x] Сборка release этого билда успешна и APK подписан (собран ранее в этом сеансе, `apksigner verify` пройден, хеш совпадает).
- [x] Lint этого билда чистый для проверок (`lintFossDebug` проходил в гейте с EXIT=0).
- [x] Существующие и новые модульные тесты проходят (139/139, 0 failures, 0 errors — из гейта этого билда).
- [ ] Все измерения в матрице ≥ 8 — **НЕТ** (3 из 9 поверхностей на планке ≥ 8).
- [x] Light и dark темы просмотрены на ключевых изменённых экранах (главная, лист добавления, категории, диалог — скриншоты `light_*` и `dark_*`).
- [~] Dynamic colour: на эмуляторе включён и работает (на скриншотах светлая/тёмная схема из обоев); переключение dynamic off (кастомная тема/бренд) отдельным скриншотом в этом прогоне не снято, проверено чтением кода fallback.
- [ ] Compact / Medium / Expanded ширины и планшет/foldable — не проверялись в этом прогоне (Layout на планшетах — открытый пункт сканера).
- [x] Font scale 1.0 и **2.0** проверены скриншотами — **найдены дефекты редактора (W4)**.
- [ ] Animation scale 0 (reduced motion) на устройстве не переключался в этом прогоне (в коде Compose используется `MotionScheme.expressive()`, Views полагаются на системные аниматоры).
- [~] Reduce blur: системная проверка `wm disable-blur 1` на этом образе заблокирована для shell‑пользователя (`SecurityException: Package android does not belong to 2000` — нужен root), но проверена **in‑app** настройка Reduce transparency — она **не работает на диалоги** (W1).
- [~] TalkBack: пакет `com.google.android.marvin.talkback` на эмуляторе есть; сервис TalkBack успешно забиндился (`Bound services: label=TalkBack`), `accessibility focus` перешёл на окно приложения и на узел `LinearLayout` с `contentDescription`. Полный интерактивный прогон по всем экранам с прослушиванием синтеза речи не выполнялся (автоматизация по дереву узлов); при этом по дереву найдена проблема бейджа (W3). Настройки доступности эмулятора восстановлены (`enabled=0`, `services=null`).
- [~] Frame timing: измерен на эмуляторе, но программный SwiftShader даёт непригодные для оценки аппаратного jank цифры — нужен замер на физическом телефоне (`references/performance.md`).
- [x] Контраст замерен количественно (4.5:1 тело / 3:1 крупное и нетекст) — найдены 4 бейджа ниже 4.5:1 (один ниже 3:1).
- [ ] RTL layout: не снимался скриншот в RTL в этом прогоне.

---

## 10. Not doing / осознанные исключения (out of scope или по решению пользователя)

| Пункт | Причина | Когда пересматривать |
|-------|---------|---------------------|
| Нижний островок только из иконок без подписей (правило «Labels stay» / Nav = 6) | Пользователь явно заказал макет нижнего бара по референсу stackd/картинке без текстовых подписей; у всех кнопок есть `contentDescription` и тач‑зоны ≥ 48dp | Если пользователь захочет полный балл Navigation ≥ 8 или голосовые подсказки по долгому нажатию — добавить tooltip/подписи без смены внешнего вида по умолчанию |
| Отсутствие Haze‑блюра на самом нижнем островке Views и топ‑барах Views | Haze 2.0.1 поддерживает только Compose; делать блюр собственного `View` запрещено скиллом. Скилл §5 для Views + MD3 предписывает токены MD3 + platform window blur — они и применены | Если главную/категории переводить на Compose‑навигационный контейнер — тогда островок можно сделать Haze‑стеклом с opaque fallback |
| Планшетный `NavigationRail` / адаптивные сетки Medium/Expanded | Приложение сфокусировано на телефон; сканер флагает это предупреждением, но пользователь заказывал телефонную панель | При выходе на планшеты / раскладушки |
| Модуль `:baselineprofile` для Macrobenchmark | Отдельный инфраструктурный модуль (длительная генерация профилей) | При оптимизации холодного старта релиза для распространения |
| Wear OS предупреждения сканера (`wear/...` альфа‑фон и кегль 11sp) | Отдельный модуль умных часов со своей платформенной темой и контекстом чтения за 1–2 секунды | Если задача коснётся Wear‑интерфейса |
