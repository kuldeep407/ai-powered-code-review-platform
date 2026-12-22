package com.example.codereview.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

/**
 * JPA AttributeConverter that transparently encrypts GitHub access tokens
 * before writing to PostgreSQL and decrypts them when loaded into entities.
 */
@Component
@Converter
public class EncryptedTokenConverter implements AttributeConverter<String, String> {

    private final TokenEncryptionService encryptionService;

    public EncryptedTokenConverter(TokenEncryptionService encryptionService) {
        this.encryptionService = encryptionService;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return encryptionService.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return encryptionService.decrypt(dbData);
    }
}
