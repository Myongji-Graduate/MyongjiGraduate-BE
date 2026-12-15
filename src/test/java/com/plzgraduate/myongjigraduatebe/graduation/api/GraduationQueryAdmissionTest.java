package com.plzgraduate.myongjigraduatebe.graduation.api;

import static com.plzgraduate.myongjigraduatebe.graduation.domain.model.GraduationCategory.COMMON_CULTURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.plzgraduate.myongjigraduatebe.auth.security.JwtAuthenticationToken;
import com.plzgraduate.myongjigraduatebe.graduation.domain.model.DetailGraduationResult;
import com.plzgraduate.myongjigraduatebe.support.WebAdaptorTestSupport;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@TestPropertySource(properties = {
    "graduation.bulkhead.enabled=true", "graduation.bulkhead.max-concurrent=1",
    "graduation.bulkhead.max-queued=0", "graduation.bulkhead.wait-timeout-ms=0"
})
class GraduationQueryAdmissionTest extends WebAdaptorTestSupport {
    private static final String DETAIL = "/api/v1/graduations/detail";
    private static final String CREDITS = "/api/v1/graduations/credits";

    @Test
    void sharesCapacityAfterAuthenticationAndValidation() throws Exception {
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        given(findCompletedCreditUseCase.findCompletedCredits(anyLong())).willAnswer(invocation -> {
            entered.countDown();
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        given(calculateSingleDetailGraduationUseCase.calculateSingleDetailGraduation(1L, COMMON_CULTURE))
            .willReturn(DetailGraduationResult.builder().graduationCategory(COMMON_CULTURE)
                .detailCategory(List.of()).build());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> mockMvc.perform(authenticated(CREDITS)).andReturn());
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                mockMvc.perform(authenticated(DETAIL).param("graduationCategory", COMMON_CULTURE.name()))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "1"))
                    .andExpect(jsonPath("$.errorCode").value("GRADUATION_QUERY_BUSY"));
                mockMvc.perform(authenticated(DETAIL).param("graduationCategory", "INVALID"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALIDATED_GRADUATION_CATEGORY"));
                mockMvc.perform(get(CREDITS)).andExpect(status().isUnauthorized());
                verifyNoInteractions(calculateSingleDetailGraduationUseCase);
            } finally {
                finish.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        }
        mockMvc.perform(authenticated(DETAIL).param("graduationCategory", COMMON_CULTURE.name()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalCredit").value(0));
    }

    private MockHttpServletRequestBuilder authenticated(String path) {
        return get(path).with(authentication(new JwtAuthenticationToken(1L, null,
            List.of(new SimpleGrantedAuthority("ROLE_USER")))));
    }
}
