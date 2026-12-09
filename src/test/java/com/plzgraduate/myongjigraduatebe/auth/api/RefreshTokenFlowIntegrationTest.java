package com.plzgraduate.myongjigraduatebe.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.entity.RefreshTokenJpaEntity;
import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.repository.RefreshTokenRepository;
import com.plzgraduate.myongjigraduatebe.user.infrastructure.adapter.persistence.entity.UserJpaEntity;
import com.plzgraduate.myongjigraduatebe.user.infrastructure.adapter.persistence.repository.UserRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 로그인에서 발급한 리프레시 토큰이 DB에 저장되고, 서버 메모리에 의존하지 않고 재발급에 쓰이는지 확인한다.
 * 테스트 트랜잭션으로 감싸지 않아 실제 요청과 같은 트랜잭션 경계에서 실행된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RefreshTokenFlowIntegrationTest {

    private static final String AUTH_ID = "refreshflow";
    private static final String PASSWORD = "refresh1234!";
    private static final String STUDENT_NUMBER = "60990124";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @AfterEach
    void cleanUp() {
        userRepository.findByAuthId(AUTH_ID).ifPresent(user -> {
            List<Long> tokenIds = refreshTokenRepository.findIdsByUserId(user.getId());
            refreshTokenRepository.deleteAllByIdInBatch(tokenIds);
            userRepository.delete(user);
        });
    }

    @DisplayName("[통합] 로그인으로 발급한 리프레시 토큰은 DB에 해시로 저장되고 액세스 토큰 재발급에 쓰인다.")
    @Test
    void refreshTokenIsPersistedAndReusable() throws Exception {
        signUp();

        String refreshToken = signIn();

        UserJpaEntity user = userRepository.findByAuthId(AUTH_ID).orElseThrow();
        List<RefreshTokenJpaEntity> stored = refreshTokenRepository.findAllById(
            refreshTokenRepository.findIdsByUserId(user.getId()));
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0).getTokenHash()).hasSize(64).isNotEqualTo(refreshToken);

        mockMvc.perform(post("/api/v1/auth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("refreshToken", refreshToken))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @DisplayName("[통합] 저장되지 않은 리프레시 토큰으로는 재발급할 수 없다.")
    @Test
    void unknownRefreshTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/auth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("refreshToken", "unknown-refresh-token"))))
            .andExpect(status().isBadRequest());
    }

    private void signUp() throws Exception {
        mockMvc.perform(post("/api/v1/users/sign-up")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of(
                    "authId", AUTH_ID,
                    "password", PASSWORD,
                    "studentNumber", STUDENT_NUMBER,
                    "engLv", "ENG34",
                    "korLv", "FREE"))))
            .andExpect(status().isOk());
    }

    private String signIn() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/sign-in")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("authId", AUTH_ID, "password", PASSWORD))))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        return node.get("refreshToken").asText();
    }

    private String json(Map<String, String> body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }
}
