package com.wallet.auth.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallet.auth.dto.RegisterRequest;
import com.wallet.auth.entity.UserCredential;
import com.wallet.auth.repository.UserCredentialRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserCredentialRepository repository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @InjectMocks
    private AuthService service;

    @Test
    void savesNewCredentialWithNullIdIgnoringIncomingIdField() throws Exception {
        ObjectMapper mapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        String json = """
                {"id": 1, "username": "alice", "email": "alice@example.com", "password": "secret"}
                """;
        RegisterRequest request = mapper.readValue(json, RegisterRequest.class);

        when(repository.findByUsername("alice")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("secret")).thenReturn("hashed");

        String result = service.saveUser(request);

        assertEquals("user added to the system", result);
        ArgumentCaptor<UserCredential> captor = ArgumentCaptor.forClass(UserCredential.class);
        verify(repository).save(captor.capture());
        UserCredential saved = captor.getValue();
        assertNull(saved.getId());
        assertEquals("alice", saved.getUsername());
        assertEquals("alice@example.com", saved.getEmail());
        assertEquals("hashed", saved.getPassword());
    }

    @Test
    void rejectsDuplicateUsername() {
        RegisterRequest request = new RegisterRequest("alice", "alice@example.com", "secret");
        when(repository.findByUsername("alice")).thenReturn(Optional.of(new UserCredential()));

        assertThrows(IllegalArgumentException.class, () -> service.saveUser(request));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsMissingUsernameOrPassword() {
        RegisterRequest blankUser = new RegisterRequest(" ", "a@b.com", "secret");
        RegisterRequest blankPass = new RegisterRequest("alice", "a@b.com", "");

        assertThrows(IllegalArgumentException.class, () -> service.saveUser(blankUser));
        assertThrows(IllegalArgumentException.class, () -> service.saveUser(blankPass));
        verifyNoInteractions(repository, passwordEncoder);
    }
}
