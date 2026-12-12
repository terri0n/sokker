package com.formulamanager.sokker.auxiliares;

import java.util.Map;

import javax.security.auth.login.LoginException;

import com.jayway.jsonpath.Configuration;

public final class LoginRequestJsonHarness {
    private LoginRequestJsonHarness() {}

    public static void main(String[] args) throws Exception {
        serializesCredentialsWithoutChangingThem();
        rejectsMissingCredentials();
        System.out.println("LoginRequestJsonHarness: OK");
    }

    @SuppressWarnings("unchecked")
    private static void serializesCredentialsWithoutChangingThem() throws Exception {
        String login = "user\\\"name";
        String password = "p\\\"ass\\\\word\nwith\tcontrols-á";
        String json = Navegador.crear_cuerpo_login(login, password);
        Object parsed = Configuration.defaultConfiguration().jsonProvider().parse(json);
        require(parsed instanceof Map, "Login payload is not a JSON object");
        Map<String, Object> payload = (Map<String, Object>) parsed;
        require(login.equals(payload.get("login")), "Login changed during JSON serialization");
        require(password.equals(payload.get("password")), "Password changed during JSON serialization");
        require(Boolean.FALSE.equals(payload.get("remember")), "remember must remain false");
    }

    private static void rejectsMissingCredentials() throws Exception {
        expectLoginException(null, "password");
        expectLoginException("", "password");
        expectLoginException("login", null);
        expectLoginException("login", "");
    }

    private static void expectLoginException(String login, String password) throws Exception {
        try {
            Navegador.crear_cuerpo_login(login, password);
            throw new AssertionError("Empty credentials were accepted");
        } catch (LoginException expected) {
            // Expected: Sokker requires both fields to have minLength 1.
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
