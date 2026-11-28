# Политика обработки персональных данных и конфиденциальности KeyNode
**Редакция:** 29 ноября 2026 года  
**Версия:** 1.0

## 1. Общие положения

1.1. Настоящая Политика описывает порядок и условия обработки персональных данных и сведения о конфиденциальности при использовании мобильного приложения **KeyNode** (далее — «Приложение»).

1.2. Политика подготовлена с учётом применимых положений законодательства Российской Федерации, в том числе Федерального закона от 27.07.2006 № 152-ФЗ «О персональных данных», и иных нормативных актов в области персональных данных в применимой редакции.

1.3. Политика относится к обработке данных Оператором, указанным в разделе 2. Она не распространяется на сайты, приложения и сервисы третьих лиц, которые пользователь открывает или использует через Приложение.

1.4. KeyNode предназначен для локального хранения пользовательских учётных данных и иных секретов. Основное хранилище Приложения предназначено для хранения на устройстве пользователя; KeyNode не предоставляет собственную облачную синхронизацию хранилища, если иное прямо не сообщается в отдельной документации или интерфейсе.

1.5. Используя Приложение, пользователь может ознакомиться с Политикой. Само использование Приложения не заменяет отдельного согласия, если такое согласие требуется законом для конкретной обработки.

## 2. Сведения об Операторе

**Оператор персональных данных:** Александрин Евгений 
**Статус:** Физическое лицо
**Адрес для обращений:** Проспект Ленина, д.2 (428000)
**Контакт по вопросам персональных данных:** example@gmail.com 
**Сайт:** в разработке

## 3. Принципы обработки

Оператор придерживается следующих принципов, применимых к осуществляемой им обработке:

- законность и справедливость;
- ограничение обработки конкретными, заранее определёнными и законными целями;
- недопущение обработки, несовместимой с целями сбора;
- минимизация состава данных;
- обеспечение точности и актуальности данных, когда это необходимо;
- ограничение сроков хранения достижением целей обработки или наличием законного основания;
- обеспечение конфиденциальности и безопасности данных.

## 4. Данные, которые обрабатываются непосредственно в Приложении

4.1. Пользователь самостоятельно вводит в локальное хранилище данные, которые может включать Приложение, например:

- названия записей, сайтов и приложений;
- адреса сайтов и идентификаторы приложений;
- логины, пароли, заметки и другие секреты;
- записи и коды двухфакторной аутентификации (если функция используется);
- Passkeys и связанные с ними данные, в объёме, предусмотренном реализацией;
- папки, коллекции, вложения и метаданные записей;
- настройки Приложения.

4.2. Эти данные предназначены для локального хранения на устройстве пользователя в зашифрованном хранилище. Оператор не получает их автоматически только в силу использования Приложения, если соответствующая передача не предусмотрена отдельной функцией и не подтверждена фактической архитектурой.

4.3. PIN-код, секретный код восстановления, пароли и содержимое хранилища являются конфиденциальными. Пользователь должен самостоятельно обеспечить безопасное хранение кодов восстановления и резервных копий.

## 5. Цели и основания обработки

В зависимости от фактически используемых функций могут применяться следующие цели и основания:

| Цель | Данные / операции | Основание |
|---|---|---|
| Работа локального хранилища | Ввод, шифрование, хранение, чтение, изменение и удаление записей на устройстве | Обработка, необходимая для предоставления функциональности Приложения пользователю; применимое основание определяется фактической моделью отношений и законодательством |
| Автозаполнение Android | Сопоставление сайта/приложения с записью, выбор набора данных и передача выбранных полей системному интерфейсу или запрашивающему приложению | Действия пользователя и предоставление выбранной функции |
| Импорт и экспорт | Обработка файлов и данных, выбранных пользователем, для импорта, экспорта и резервного копирования | Инициированное пользователем действие |
| Проверка паролей на известные утечки | Если функция включена: обработка хеша пароля и передача ограниченного фрагмента хеша стороннему сервису по используемому протоколу | Инициированное пользователем действие; условия стороннего сервиса |
| Получение внешних ресурсов | Если реализовано: запрос иконки сайта, сетевого ресурса или иных данных | Использование соответствующей функции |
| Поддержка и обращения | Сведения, добровольно предоставленные пользователем в обращении | Обращение пользователя и применимое законное основание |

Таблица не является утверждением о наличии каждой функции в любой сборке. Оператор должен актуализировать её с учётом реально включённых функций и используемых SDK.

## 6. Передача данных и сторонние сервисы

6.1. Основное хранилище KeyNode предназначено для локального хранения. Оператор не заявляет о передаче содержимого хранилища на собственные серверы, если такая передача не реализована.

6.2. При использовании отдельных функций может происходить взаимодействие с внешними сервисами, например:

- проверка известных утечек паролей;
- получение favicon или иных внешних ресурсов;
- работа системных сервисов Android;
- открытие сайтов и приложений третьих лиц.

6.3. Перед использованием сетевой функции пользователь должен учитывать, что внешний сервис может получать технические данные запроса, включая IP-адрес, время запроса, сведения о клиенте и данные, предусмотренные протоколом соответствующей функции. Точный состав зависит от реализации и политики внешнего поставщика.

6.4. При проверке утечек пароля следует использовать только реализованный протокол с минимизацией передаваемой информации (например, k-anonymity, если он предусмотрен текущей сборкой). Оператор не должен утверждать, что исходный пароль или полный хеш не передаются, пока это не подтверждено проверкой кода и сетевого поведения.

6.5. Оператор не продаёт персональные данные. Передача данных допускается только при наличии применимого правового основания, для работы выбранной пользователем функции, по поручению обработки при соблюдении законных требований или в случаях, предусмотренных законодательством Российской Федерации.

## 7. Локализация, шифрование и меры безопасности

7.1. Приложение предусматривает локальное зашифрованное хранилище. В описании архитектуры KeyNode заявлены AES-256-GCM и механизмы Android Keystore. Конкретный уровень аппаратной защиты зависит от устройства и реализации Android.

7.2. Приложение может использовать PIN-код, секретный код восстановления, биометрическую аутентификацию и автоматическую блокировку, в зависимости от конфигурации пользователя и доступности функций на устройстве.

7.3. Оператор принимает или обеспечивает принятие разумных технических и организационных мер безопасности, соответствующих характеру обработки и применимым требованиям законодательства, при осуществлении обработки персональных данных Оператором.

7.4. Локальное шифрование не гарантирует абсолютную защиту при компрометации операционной системы, наличии вредоносного ПО, root-доступа, эксплуатации уязвимостей, физическом доступе к разблокированному устройству или неправильном хранении PIN-кода и резервной копии.

7.5. Пользователь отвечает за безопасное хранение экспортированных файлов. CSV, XLSX и другие незашифрованные форматы экспорта могут содержать секреты в открытом виде. Для резервного копирования следует использовать поддерживаемый Приложением зашифрованный формат и надёжную парольную фразу.

## 8. Сроки хранения и уничтожение

8.1. Данные локального хранилища хранятся на устройстве пользователя до их удаления пользователем, удаления Приложения, сброса устройства или иного события, предусмотренного Android и реализацией Приложения.

8.2. Сведения, которые Оператор фактически получает при обращениях или иных взаимодействиях, хранятся не дольше, чем необходимо для цели обработки, выполнения законных обязанностей и разрешения обращений или споров.

8.3. При достижении целей обработки, отсутствии иных законных оснований или получении законного требования прекращения обработки Оператор прекращает обработку и уничтожает данные либо обеспечивает их уничтожение в сроки и порядке, предусмотренных законодательством Российской Федерации.

8.4. Удаление данных из локального хранилища самим пользователем не обязательно удаляет копии, которые пользователь ранее экспортировал, сохранил в облаке устройства или передал третьим лицам.

## 9. Права субъекта персональных данных

В случаях, когда Оператор обрабатывает персональные данные пользователя, субъект вправе, в пределах и порядке, предусмотренных законодательством Российской Федерации:

- получать информацию об обработке его персональных данных;
- требовать уточнения, блокирования или уничтожения данных, если они являются неполными, устаревшими, неточными, незаконно полученными или не нужны для заявленной цели;
- отзывать согласие, если обработка основана на согласии, с учётом законных оснований дальнейшей обработки;
- обращаться к Оператору по вопросам обработки персональных данных;
- обжаловать действия или бездействие Оператора в уполномоченный орган или суд.

Для обращения используйте контакт, указанный в разделе 2. В обращении рекомендуется указать суть требования и сведения, необходимые для рассмотрения, не отправляя пароли, PIN-коды, секретные коды восстановления или содержимое хранилища.

## 10. Обращения и порядок ответа

10.1. Запросы по обработке персональных данных направляются на контакт, указанный в разделе 2.

10.2. Оператор рассматривает запросы и предоставляет ответ, принимает меры по уточнению, блокированию, прекращению обработки или уничтожению данных в сроки, предусмотренные применимым законодательством.

10.3. Для подтверждения личности заявителя Оператор вправе запросить разумные сведения, необходимые и допустимые законом, но не должен запрашивать пароли, PIN-коды, секретный код восстановления или полный экспорт хранилища.

## 11. Дети

Приложение не предназначено для самостоятельной обработки данных детей в случаях, когда такое использование требует специальных правовых оснований или согласия законного представителя. Если Оператор узнает, что обработка данных осуществлялась без необходимого основания, он принимает меры в соответствии с применимым законодательством.

## 12. Изменение Политики

12.1. Оператор вправе обновлять Политику при изменении Приложения, целей обработки, используемых технологий или требований законодательства.

12.2. Новая редакция публикуется по адресу, где размещена Политика, с указанием даты редакции. Пользователю рекомендуется периодически проверять её.

12.3. Если изменение требует отдельного согласия, такое согласие запрашивается отдельно в предусмотренном законом порядке.

## 13. Контакты

**Оператор:** Александрин Евгений 
**Адрес:** Проспект Ленина, д.2 (428000) 
**Электронная почта для запросов:** example@gmail.com 
**Дата редакции:** 29 ноября 2026 года

---

---

# KeyNode Privacy Policy
**Revision:** November 29, 2026  
**Version:** 1.0

## 1. General provisions

1.1. This Policy describes the procedures and conditions for processing personal data and privacy-related information when using the **KeyNode** mobile application (the “App”).

1.2. This Policy has been prepared with due regard to applicable legislation of the Russian Federation, including Federal Law No. 152-FZ of July 27, 2006, “On Personal Data,” and other applicable regulatory acts concerning personal data, as amended from time to time.

1.3. This Policy applies to the processing of data by the Operator identified in Section 2. It does not apply to websites, applications, or services of third parties that a user opens or uses through the App.

1.4. KeyNode is intended for local storage of user credentials and other secrets. The App’s primary vault is intended to be stored on the user’s device. KeyNode does not provide its own cloud synchronization of the vault unless otherwise expressly stated in separate documentation or in the App interface.

1.5. Users may review this Policy while using the App. Use of the App does not replace separate consent where such consent is required by law for a particular processing activity.

## 2. Operator information

**Personal Data Operator:** Evgeny Alexandrin  
**Status:** Individual  
**Address for requests:** Lenin Avenue, building 2 (428000)  
**Contact for personal-data matters:** example@gmail.com  
**Website:** Under development

## 3. Processing principles

The Operator adheres to the following principles, as applicable to the processing carried out:

- lawfulness and fairness;
- limitation of processing to specific, predetermined, and lawful purposes;
- prevention of processing incompatible with the purposes of collection;
- data minimization;
- accuracy and relevance of data, where necessary;
- retention limitation to the achievement of purposes or the existence of a lawful basis;
- confidentiality and security of data.

## 4. Data processed directly within the App

4.1. Users enter data into the local vault themselves. Such data may include, for example:

- entry, website, and application names;
- website addresses and application identifiers;
- usernames, passwords, notes, and other secrets;
- two-factor authentication records and codes (if the feature is used);
- Passkeys and related data, to the extent provided by the implementation;
- folders, collections, attachments, and entry metadata;
- App settings.

4.2. This data is intended to be stored locally on the user’s device in an encrypted vault. The Operator does not automatically receive this data merely as a result of using the App, unless such transfer is provided for by a specific feature and confirmed by the actual architecture.

4.3. PINs, recovery codes, passwords, and vault contents are confidential. Users must ensure the secure storage of recovery codes and backups themselves.

## 5. Purposes and legal bases for processing

Depending on the features actually used, the following purposes and legal bases may apply:

| Purpose | Data / operations | Legal basis |
|---|---|---|
| Operation of the local vault | Entering, encrypting, storing, reading, modifying, and deleting entries on the device | Processing necessary to provide App functionality to the user; the applicable basis is determined by the actual relationship and legislation |
| Android Autofill | Matching a website/app to an entry, selecting a dataset, and transferring selected fields to the system interface or requesting application | User action and provision of the selected feature |
| Import and export | Processing user-selected files and data for import, export, and backup | Action initiated by the user |
| Checking passwords against known breaches | If enabled: processing a password hash and transferring a limited hash fragment to a third-party service according to the protocol used | Action initiated by the user; terms of the third-party service |
| Retrieval of external resources | If implemented: requesting a website icon, network resource, or other data | Use of the relevant feature |
| Support and inquiries | Information voluntarily provided by the user in an inquiry | User inquiry and applicable lawful basis |

The table does not assert that every feature is present in every build. The Operator must update it to reflect the features actually enabled and the SDKs used.

## 6. Data transfers and third-party services

6.1. The primary KeyNode vault is intended for local storage. The Operator does not claim that vault contents are transferred to the Operator’s own servers unless such transfer is implemented.

6.2. When certain features are used, the App may interact with external services, for example:

- checking passwords against known breaches;
- retrieving favicons or other external resources;
- using Android system services;
- opening third-party websites and applications.

6.3. Before using a network feature, users should take into account that an external service may receive technical request data, including an IP address, request time, client information, and data required by the relevant feature’s protocol. The exact data depends on the implementation and the external provider’s policy.

6.4. Password-breach checking should use only the implemented protocol with minimized disclosure of information (for example, k-anonymity, if provided by the current build). The Operator must not claim that the original password or full hash is not transferred unless this has been confirmed by code review and network-behavior testing.

6.5. The Operator does not sell personal data. Data transfers are permitted only where an applicable legal basis exists, to operate a feature selected by the user, under a processing arrangement that complies with legal requirements, or where required by the legislation of the Russian Federation.

## 7. Local storage, encryption, and security measures

7.1. The App provides an encrypted local vault. The KeyNode architecture description specifies AES-256-GCM and Android Keystore mechanisms. The specific hardware protection level depends on the device and Android implementation.

7.2. Depending on the user’s configuration and device capabilities, the App may use a PIN, recovery code, biometric authentication, and automatic locking.

7.3. When processing personal data, the Operator adopts or ensures the adoption of reasonable technical and organizational security measures appropriate to the nature of the processing and applicable legal requirements.

7.4. Local encryption does not guarantee absolute protection if the operating system is compromised, malware is present, root access is available, vulnerabilities are exploited, physical access is obtained to an unlocked device, or PINs and backups are stored improperly.

7.5. Users are responsible for securely storing exported files. CSV, XLSX, and other unencrypted export formats may contain secrets in plaintext. For backups, users should use an encrypted format supported by the App and a reliable passphrase.

## 8. Retention periods and destruction

8.1. Local vault data is stored on the user’s device until the user deletes it, the App is uninstalled, the device is reset, or another event occurs as provided by Android and the App implementation.

8.2. Information actually received by the Operator through inquiries or other interactions is retained no longer than necessary for the processing purpose, fulfillment of legal obligations, and resolution of inquiries or disputes.

8.3. When processing purposes have been achieved, no other lawful basis remains, or a lawful request to terminate processing is received, the Operator ceases processing and deletes the data or arranges for its deletion within the periods and procedures provided by the legislation of the Russian Federation.

8.4. Deletion of data from the local vault by the user does not necessarily delete copies that the user previously exported, stored in the device’s cloud, or transferred to third parties.

## 9. Rights of personal-data subjects

Where the Operator processes a user’s personal data, the data subject may, within the scope and procedure provided by the legislation of the Russian Federation:

- obtain information about the processing of their personal data;
- request correction, blocking, or deletion of data if it is incomplete, outdated, inaccurate, unlawfully obtained, or unnecessary for the stated purpose;
- withdraw consent where processing is based on consent, subject to lawful grounds for further processing;
- contact the Operator regarding the processing of personal data;
- challenge the Operator’s actions or omissions before an authorized authority or court.

For requests, use the contact specified in Section 2. The request should state its purpose and include information necessary for consideration. Users should not send passwords, PINs, recovery codes, or vault contents.

## 10. Requests and response procedure

10.1. Requests concerning the processing of personal data should be sent to the contact specified in Section 2.

10.2. The Operator reviews requests and provides responses, and takes measures to correct, block, terminate processing, or delete data within the time limits provided by applicable legislation.

10.3. To verify the requester’s identity, the Operator may request reasonable information that is necessary and permitted by law, but must not request passwords, PINs, recovery codes, or a complete vault export.

## 11. Children

The App is not intended for independent processing of children’s data in cases where such use requires special legal grounds or consent from a legal representative. If the Operator becomes aware that data has been processed without the required basis, the Operator takes measures in accordance with applicable legislation.

## 12. Changes to the Policy

12.1. The Operator may update this Policy when the App, processing purposes, technologies used, or legal requirements change.

12.2. A new version is published at the address where the Policy is hosted, with the revision date indicated. Users are advised to review it periodically.

12.3. If an amendment requires separate consent, such consent will be obtained separately in the manner prescribed by law.

## 13. Contacts

**Operator:** Evgeny Alexandrin  
**Address:** Lenin Avenue, building 2 (428000)  
**Email for inquiries:** example@gmail.com  
**Revision date:** November 29, 2026