# Перевірка City Events API у Postman

## Обліковий запис і профіль

### 1. Реєстрація організатора

`POST {{baseUrl}}/api/auth/register` · **No Auth**

```json
{
  "email": "postman.user.{{$guid}}@example.com",
  "password": "{{userPassword}}",
  "displayName": "Андрій"
}
```

Очікується **201 Created**. Відповідь містить `user`, `accessToken`, `refreshToken`, `tokenType`, `expiresIn` і `refreshExpiresAt`. Випадковий email дозволяє повторити прогін із новим користувачем.

**Post-response**

```javascript
pm.test("Організатора зареєстровано й отримано пару токенів", () => {
    pm.response.to.have.status(201);
    const data = pm.response.json();
    pm.expect(data.user.id).to.be.a("number");
    pm.expect(data.user.email).to.be.a("string").and.not.be.empty;
    pm.expect(data.user.role).to.eql("USER");
    pm.expect(data.tokenType).to.eql("Bearer");
    pm.expect(data.expiresIn).to.be.above(0);
    pm.expect(Number.isFinite(Date.parse(data.refreshExpiresAt))).to.eql(true);
    pm.expect(data.accessToken).to.be.a("string").and.not.be.empty;
    pm.expect(data.refreshToken).to.be.a("string").and.not.be.empty;
    pm.environment.set("userId", String(data.user.id));
    pm.environment.set("userEmail", data.user.email);
    pm.environment.set("userAccessToken", data.accessToken);
    pm.environment.set("userRefreshToken", data.refreshToken);
});
```

### 2. Перегляд власного профілю

`GET {{baseUrl}}/api/users/me` · **USER**

Очікується **200 OK** і профіль зареєстрованого організатора.

**Post-response**

```javascript
pm.test("Повернувся профіль поточного користувача", () => {
    pm.response.to.have.status(200);
    const user = pm.response.json();
    pm.expect(String(user.id)).to.eql(pm.environment.get("userId"));
    pm.expect(user.email).to.eql(pm.environment.get("userEmail"));
    pm.expect(user.displayName).to.eql("Андрій");
    pm.expect(user.role).to.eql("USER");
});
```

### 3. Редагування імені

`PATCH {{baseUrl}}/api/users/me` · **USER**

```json
{
  "displayName": "Андрій Антонов"
}
```

Очікується **200 OK** і змінене ім’я в профілі.

**Post-response**

```javascript
pm.test("Ім’я оновлено для того самого користувача", () => {
    pm.response.to.have.status(200);
    const user = pm.response.json();
    pm.expect(String(user.id)).to.eql(pm.environment.get("userId"));
    pm.expect(user.displayName).to.eql("Андрій Антонов");
});
```

### 4. Оновлення токенів організатора

`POST {{baseUrl}}/api/auth/refresh` · **No Auth**

```json
{
  "refreshToken": "{{userRefreshToken}}"
}
```

Очікується **200 OK** і нова пара токенів. Після цього колекція використовує збережені нові значення.

**Post-response**

```javascript
pm.test("Refresh-токен замінено, обидва токени збережено", () => {
    pm.response.to.have.status(200);
    const data = pm.response.json();
    pm.expect(String(data.user.id)).to.eql(pm.environment.get("userId"));
    pm.expect(data.accessToken).to.be.a("string").and.not.be.empty;
    pm.expect(data.refreshToken).to.be.a("string").and.not.be.empty;
    pm.expect(data.refreshToken).not.to.eql(pm.environment.get("userRefreshToken"));
    pm.environment.set("userAccessToken", data.accessToken);
    pm.environment.set("userRefreshToken", data.refreshToken);
});
```

## Довідники та інтереси

### 5. Перегляд категорій

`GET {{baseUrl}}/api/categories` · **No Auth**

Очікується **200 OK**. Для події скрипт вибирає категорію з кодом `it`.

**Post-response**

```javascript
pm.test("Довідник містить категорію it", () => {
    pm.response.to.have.status(200);
    const categories = pm.response.json();
    pm.expect(categories).to.be.an("array").and.not.be.empty;
    const category = categories.find(item => item.code === "it");
    pm.expect(category, "Початкова категорія it").to.exist;
    pm.expect(category.id).to.be.a("number").and.be.above(0);
    pm.environment.set("categoryId", String(category.id));
});
```

### 6. Перегляд тегів категорії

`GET {{baseUrl}}/api/tags?categoryId={{categoryId}}` · **No Auth**

Очікується **200 OK**. Скрипт зберігає один тег цієї категорії.

**Post-response**

```javascript
pm.test("Теги належать вибраній категорії", () => {
    pm.response.to.have.status(200);
    const tags = pm.response.json();
    const categoryId = Number(pm.environment.get("categoryId"));
    pm.expect(tags).to.be.an("array").and.not.be.empty;
    tags.forEach(tag => pm.expect(tag.categoryIds).to.include(categoryId));
    pm.expect(tags[0].id).to.be.a("number").and.be.above(0);
    pm.environment.set("tagId", String(tags[0].id));
});
```

### 7. Збереження інтересів

`PUT {{baseUrl}}/api/users/me/interests` · **USER**

```json
{
  "tagIds": [{{tagId}}]
}
```

Очікується **200 OK** зі списком збережених інтересів.

**Post-response**

```javascript
pm.test("Збережено вибраний тег", () => {
    pm.response.to.have.status(200);
    const tags = pm.response.json();
    pm.expect(tags.map(tag => tag.id)).to.eql([Number(pm.environment.get("tagId"))]);
});
```

### 8. Перегляд інтересів

`GET {{baseUrl}}/api/users/me/interests` · **USER**

Очікується **200 OK**. Окремий запит підтверджує, що вибір збережено.

**Post-response**

```javascript
pm.test("Профіль повертає збережений інтерес", () => {
    pm.response.to.have.status(200);
    const tags = pm.response.json();
    pm.expect(tags.map(tag => tag.id)).to.eql([Number(pm.environment.get("tagId"))]);
});
```

## Створення події

### 9. Подання нової події

`POST {{baseUrl}}/api/events` · **USER**

**Pre-request** у вкладці **Scripts → Pre-request** встановлює початок через два дні й тривалість дві години.

```javascript
const start = Date.now() + 2 * 24 * 60 * 60 * 1000;
pm.environment.set("startsAt", new Date(start).toISOString());
pm.environment.set("endsAt", new Date(start + 2 * 60 * 60 * 1000).toISOString());
```

**Тіло запиту**

```json
{
  "title": "Зустріч Java-спільноти postman-{{userId}}",
  "description": "Обговорення Spring Boot та мобільної розробки.",
  "startsAt": "{{startsAt}}",
  "endsAt": "{{endsAt}}",
  "venueName": "Простір для зустрічей",
  "address": "Київ, вул. Хрещатик",
  "latitude": 50.4501,
  "longitude": 30.5234,
  "priceUah": 0,
  "participantLimit": 20,
  "categoryIds": [{{categoryId}}],
  "tagIds": [{{tagId}}]
}
```

Очікується **201 Created**. Подія має статус `PENDING`. Скрипт зберігає її `id` та `version` для наступних запитів.

**Post-response**

```javascript
pm.test("Створено власну подію зі статусом PENDING", () => {
    pm.response.to.have.status(201);
    const event = pm.response.json();
    pm.expect(event.id).to.be.a("number").and.be.above(0);
    pm.expect(String(event.organizerId)).to.eql(pm.environment.get("userId"));
    pm.expect(event.status).to.eql("PENDING");
    pm.expect(event.cityCode).to.eql("KYIV");
    pm.expect(event.version).to.eql(0);
    pm.expect(pm.response.headers.get("Location")).to.include(`/api/events/${event.id}`);
    pm.environment.set("eventId", String(event.id));
    pm.environment.set("eventVersion", String(event.version));
});
```

### 10. Перегляд власних подій

`GET {{baseUrl}}/api/events/my?page=0&size=20` · **USER**

Очікується **200 OK**. Організатор бачить щойно створену заявку.

**Post-response**

```javascript
pm.test("Заявка є у списку власних подій", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json().content.find(item => String(item.id) === pm.environment.get("eventId"));
    pm.expect(event).to.exist;
    pm.expect(event.status).to.eql("PENDING");
});
```

### 11. Перевірка афіші до схвалення

`GET {{baseUrl}}/api/events?q=postman-{{userId}}&categoryId={{categoryId}}` · **No Auth**

Очікується **200 OK**. Нова заявка відсутня у публічній афіші.

**Post-response**

```javascript
pm.test("Подія PENDING відсутня у публічній афіші", () => {
    pm.response.to.have.status(200);
    const ids = pm.response.json().content.map(event => String(event.id));
    pm.expect(ids).not.to.include(pm.environment.get("eventId"));
});
```

## Модерація, виправлення та повторне подання

### 12. Вхід адміністратора

`POST {{baseUrl}}/api/auth/login` · **No Auth**

```json
{
  "email": "{{adminEmail}}",
  "password": "{{adminPassword}}"
}
```

Очікується **200 OK** і окрема пара токенів адміністратора.

**Post-response**

```javascript
pm.test("Підтверджено роль ADMIN і збережено токени адміністратора", () => {
    pm.response.to.have.status(200);
    const data = pm.response.json();
    pm.expect(data.user.role).to.eql("ADMIN");
    pm.expect(String(data.user.id)).not.to.eql(pm.environment.get("userId"));
    pm.expect(data.accessToken).to.be.a("string").and.not.be.empty;
    pm.expect(data.refreshToken).to.be.a("string").and.not.be.empty;
    pm.environment.set("adminAccessToken", data.accessToken);
    pm.environment.set("adminRefreshToken", data.refreshToken);
});
```

### 13. Перегляд черги модерації

`GET {{baseUrl}}/api/admin/events?page=0&size=100` · **ADMIN**

Очікується **200 OK**. Скрипт знаходить заявку за збереженим ID та бере `version` із черги для рішення. Якщо в локальній БД понад 100 заявок, змініть `page` на сторінку з тестовою подією під час ручного прогону.

**Post-response**

```javascript
pm.test("У черзі є заявка з актуальною версією", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json().content.find(item => String(item.id) === pm.environment.get("eventId"));
    pm.expect(event, "Подія має бути на поточній сторінці черги").to.exist;
    pm.expect(event.status).to.eql("PENDING");
    pm.expect(event.version).to.be.a("number");
    pm.environment.set("eventVersion", String(event.version));
});
```

### 14. Спроба відхилення без причини

`POST {{baseUrl}}/api/admin/events/{{eventId}}/reject` · **ADMIN**

```json
{
  "expectedVersion": {{eventVersion}}
}
```

Очікується **400 Bad Request** із `detail: "Validation failure"`. Відповідь містить загальне повідомлення про помилку валідації. Запит № 15 із тією самою версією та заповненим `reason` має повернути `200 OK`.

**Post-response**

```javascript
pm.test("Відхилення вимагає причину", () => {
    pm.response.to.have.status(400);
    const problem = pm.response.json();
    pm.expect(problem.status).to.eql(400);
    pm.expect(problem.detail).to.eql("Validation failure");
});
```

### 15. Відхилення із причиною

`POST {{baseUrl}}/api/admin/events/{{eventId}}/reject` · **ADMIN**

```json
{
  "expectedVersion": {{eventVersion}},
  "reason": "Уточніть номер будинку."
}
```

Очікується **200 OK**, статус `REJECTED` і збережена причина.

**Post-response**

```javascript
pm.test("Заявку відхилено із зазначеною причиною", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(String(event.id)).to.eql(pm.environment.get("eventId"));
    pm.expect(event.status).to.eql("REJECTED");
    pm.expect(event.rejectionReason).to.eql("Уточніть номер будинку.");
    pm.expect(event.version).to.be.above(Number(pm.environment.get("eventVersion")));
    pm.environment.set("eventVersion", String(event.version));
});
```

### 16. Перегляд власної події після відхилення

`GET {{baseUrl}}/api/events/{{eventId}}` · **USER**

Очікується **200 OK**. Організатор бачить причину відхилення.

**Post-response**

```javascript
pm.test("Організатор бачить причину відхилення", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(String(event.id)).to.eql(pm.environment.get("eventId"));
    pm.expect(event.status).to.eql("REJECTED");
    pm.expect(event.rejectionReason).to.eql("Уточніть номер будинку.");
});
```

### 17. Виправлення адреси

`PUT {{baseUrl}}/api/events/{{eventId}}` · **USER**

```json
{
  "title": "Зустріч Java-спільноти postman-{{userId}}",
  "description": "Обговорення Spring Boot та мобільної розробки.",
  "startsAt": "{{startsAt}}",
  "endsAt": "{{endsAt}}",
  "venueName": "Простір для зустрічей",
  "address": "Київ, вул. Хрещатик, 1",
  "latitude": 50.4501,
  "longitude": 30.5234,
  "priceUah": 0,
  "participantLimit": 20,
  "categoryIds": [{{categoryId}}],
  "tagIds": [{{tagId}}]
}
```

Очікується **200 OK**. Адреса змінюється, статус `REJECTED` і причина зберігаються до повторного подання.

**Post-response**

```javascript
pm.test("Адресу оновлено, заявка залишається відхиленою", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(event.address).to.eql("Київ, вул. Хрещатик, 1");
    pm.expect(event.status).to.eql("REJECTED");
    pm.expect(event.rejectionReason).to.eql("Уточніть номер будинку.");
    pm.environment.set("eventVersion", String(event.version));
});
```

### 18. Повторне подання

`POST {{baseUrl}}/api/events/{{eventId}}/resubmit` · **USER**

Очікується **200 OK**. Подія знову має статус `PENDING`, а причина відхилення очищена.

**Post-response**

```javascript
pm.test("Виправлена заявка повернулася на модерацію", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(event.status).to.eql("PENDING");
    pm.expect(event.rejectionReason).to.eql(null);
    pm.expect(event.version).to.be.above(Number(pm.environment.get("eventVersion")));
    pm.environment.set("eventVersion", String(event.version));
});
```

### 19. Схвалення виправленої події

`POST {{baseUrl}}/api/admin/events/{{eventId}}/approve` · **ADMIN**

Під час ручної демонстрації можна повторити № 13, щоб адміністратор побачив виправлену адресу та підтвердив актуальну версію.

```json
{
  "expectedVersion": {{eventVersion}}
}
```

Очікується **200 OK** і статус `APPROVED`.

**Post-response**

```javascript
pm.test("Підтверджено схвалення виправленої події", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(event.status).to.eql("APPROVED");
    pm.expect(event.address).to.eql("Київ, вул. Хрещатик, 1");
    pm.expect(event.rejectionReason).to.eql(null);
    pm.environment.set("eventVersion", String(event.version));
});
```

## Публічна афіша та скасування

### 20. Перегляд афіші з фільтром за категорією

`GET {{baseUrl}}/api/events?q=postman-{{userId}}&categoryId={{categoryId}}` · **No Auth**

Очікується **200 OK**. Схвалена подія з’являється в афіші й відповідає вибраній категорії. Параметр `q` допомагає знайти її за позначкою в назві.

**Post-response**

```javascript
pm.test("Схвалена подія є в афіші вибраної категорії", () => {
    pm.response.to.have.status(200);
    const events = pm.response.json().content;
    const ids = events.map(event => String(event.id));
    pm.expect(ids).to.include(pm.environment.get("eventId"));
    const categoryId = Number(pm.environment.get("categoryId"));
    events.forEach(event => pm.expect(event.categoryIds).to.include(categoryId));
});
```

### 21. Перегляд публічних деталей

`GET {{baseUrl}}/api/events/{{eventId}}/public` · **No Auth**

Очікується **200 OK** із публічними даними схваленої події.

**Post-response**

```javascript
pm.test("Гість бачить деталі події без внутрішніх полів модерації", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(String(event.id)).to.eql(pm.environment.get("eventId"));
    pm.expect(event.address).to.eql("Київ, вул. Хрещатик, 1");
    pm.expect(event).not.to.have.property("version");
    pm.expect(event).not.to.have.property("rejectionReason");
});
```

### 22. Скасування події організатором

`POST {{baseUrl}}/api/events/{{eventId}}/cancel` · **USER**

Очікується **200 OK**. Відповідь має дату `cancelledAt`, а статус модерації залишається `APPROVED`.

**Post-response**

```javascript
pm.test("Подію скасовано зі збереженням статусу модерації", () => {
    pm.response.to.have.status(200);
    const event = pm.response.json();
    pm.expect(String(event.id)).to.eql(pm.environment.get("eventId"));
    pm.expect(event.status).to.eql("APPROVED");
    pm.expect(Number.isFinite(Date.parse(event.cancelledAt))).to.eql(true);
    pm.environment.set("eventVersion", String(event.version));
});
```

### 23. Перевірка публічних деталей після скасування

`GET {{baseUrl}}/api/events/{{eventId}}/public` · **No Auth**

Очікується **404 Not Found**.

**Post-response**

```javascript
pm.test("Скасована подія недоступна гостю", () => {
    pm.response.to.have.status(404);
    pm.expect(pm.response.json().detail).to.eql("Event not found.");
});
```

### 24. Вихід організатора

`POST {{baseUrl}}/api/auth/logout` · **No Auth**

```json
{
  "refreshToken": "{{userRefreshToken}}"
}
```

Очікується **204 No Content**. Сервер відкликає refresh-сеанс. Скрипт очищає локальні токени організатора. Уже виданий access token має власний строк дії.

**Post-response**

```javascript
pm.test("Сеанс завершено, токени організатора очищено", () => {
    pm.response.to.have.status(204);
    pm.expect(pm.response.text()).to.eql("");
    pm.environment.set("userAccessToken", "");
    pm.environment.set("userRefreshToken", "");
});
```