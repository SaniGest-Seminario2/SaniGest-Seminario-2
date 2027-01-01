# Shared validations

`com.sanigest:validation` groups Jakarta Bean Validation errors and converts enum values, without depending on HTTP, gRPC or Spring. Add the dependency `com.sanigest:validation:0.1.0-SNAPSHOT` and configure a Bean Validation provider in each service (for example, `spring-boot-starter-validation`).

```java
var errors = new ValidationErrors();
var type = errors.parseEnum(Type.class, input, "type");
errors.validate(validator, request);
if (errors.hasErrors()) {
    throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
}
```

Errors are sorted by field and one message per field is returned; required fields take priority over format errors. For an invalid enum the allowed values are shown; to require it use `@NotNull` in the DTO. Specific fields can be left out of the validation by passing their names to `validate`. The rules and messages of each field are still declared in each service's DTO.

`@ValidEmail` validates the email's format and requires a domain with a dot; `@ValidCurrency` validates ISO 4217 codes recognized by Java. To make them required, combine these annotations with `@NotBlank`. They do not verify that the mailbox exists or that the currency is in use in a country.

`Texts` normalizes optional texts, which arrive over gRPC as an empty string, and folds them to compare while ignoring case and accents.
