# Политика конфиденциальности CardHolder / Privacy Policy

Дата обновления: 25 декабря 2026 г.

## Кратко

CardHolder хранит скидочные и дисконтные карты на устройстве пользователя. Разработчик не получает доступ к номерам ваших карт, штрихкодам, фотографиям или резервным копиям. У приложения нет собственного сервера, рекламных сетей или аналитических трекеров.

## Где хранятся данные

- Карты, заметки, категории и изображения хранятся локально в приватной базе и файловой папке приложения на вашем телефоне Android.
- Файлы экспорта (`.cardholder` или архивы) создаются только по вашему явному запросу и передаются туда, куда вы их отправляете (мессенджер, Bluetooth, память телефона и т.д.).

## Резервное копирование на Google Диск (опционально)

- Функция включается только вами в разделе «Импорт / экспорт» → «Резервная копия».
- Используется OAuth2‑scope `https://www.googleapis.com/auth/drive.appdata`. Он даёт доступ **только к скрытой папке приложения** (`appDataFolder`) на вашем Google Диске. Приложение не видит и не читает остальные файлы вашего Диска.
- Резервные копии отправляются напрямую с вашего устройства в ваш Google‑аккаунт по защищённому соединению HTTPS. Они не проходят через серверы разработчика и недоступны разработчику.
- OAuth‑токены получаются и обрабатываются сервисами Google Play; пароль от Google приложению никогда не сообщается.
- Удалить копии можно самостоятельно в Google Диске, а отозвать выданный доступ приложению можно в любой момент в настройках вашего Google‑аккаунта: [Google Account → Security → Third-party apps & services](https://myaccount.google.com/permissions).

## Обновления приложения

- При ручной или автоматической проверке обновлений приложение запрашивает публичную информацию о релизах через публичный API GitHub (`api.github.com`) и скачивает установочный APK с `github.com` только после вашего согласия.
- Вместе с этим сетевым запросом GitHub может видеть стандартные сетевые данные соединения (IP‑адрес, User‑Agent) по своим правилам обработки данных.

## Удаление данных

Удаление данных приложения в настройках Android или удаление приложения стирает локальные карты на устройстве. На скрытую папку на вашем Google Диске это не влияет — удалить сохранённые там резервные копии можно отдельно.

---

CardHolder stores loyalty cards locally on your Android device. No card data is sent to the developer: there is no developer backend, no ads, and no analytics trackers. Optional Google Drive backups are uploaded directly from your device to your own hidden Google Drive `appDataFolder` via the non-sensitive `drive.appdata` OAuth scope. Update checks query the public GitHub Releases API and download APKs from GitHub. You can revoke Drive access anytime at https://myaccount.google.com/permissions.
