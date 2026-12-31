# HTTP response

`ApiResponse<T>` is the format of every response of the gateway: `success`, `message`, `data` and, in errors, `errors`. It does not depend on Spring. Use `ApiResponse.success(message, data)` and `ApiResponse.error(message, data)`; the service decides the HTTP status.

`message` and `data` are technical texts in English. What a person reads comes from the application, in their language.

## Error codes

The services never throw a text for the user: they throw a **code** with its data. `ApiResponse.error` separates them, and the application shows the text of its language file.

```java
errors.reject("name", "required");
errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "quantity: between(min=1|max=100)");
```

```json
{
  "success": false,
  "message": "Validation error",
  "data": "name: Required",
  "errors": [{ "field": "name", "code": "required", "params": {}, "message": "Required" }]
}
```

Data goes in parentheses as `name=value`, separated by `|`. Several errors are separated by `; `.

Only errors 400, 415 and 429 need a code. The others carry no detail: their message is in English, for the log, and the application has its own text for each status.

### Add an error

1. Throw a new code in the service.
2. Add it to `src/main/resources/error-messages.properties` with its text in English. `{max}` is a piece of data.
3. Add the same code to `src/shared/i18n/es/server.ts` and `en/server.ts` in the frontend. The text in `en` is the same as in step 2.

The tests fail if a step is missing: `ErrorSourcesTest` reads the services' code, and `serverErrors.test.ts` compares the frontend with the catalog. `ErrorSourcesTest` also fails if the code contains a text in Spanish.

### Add a language

The backend does not change for errors. Add the language's folder to `src/shared/i18n` in the frontend: it does not compile if a code is missing.
