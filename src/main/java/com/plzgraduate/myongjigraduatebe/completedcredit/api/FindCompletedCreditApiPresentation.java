package com.plzgraduate.myongjigraduatebe.completedcredit.api;

import com.plzgraduate.myongjigraduatebe.completedcredit.api.dto.CompletedCreditResponse;
import com.plzgraduate.myongjigraduatebe.core.exception.ExceptionResponse;
import com.plzgraduate.myongjigraduatebe.core.meta.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;

@Tag(name = "CompletedCredit")
public interface FindCompletedCreditApiPresentation {

	@Operation(summary = "기이수 학점 조회", description = "유저의 기이수 학점 조회 API")
	@SecurityRequirement(name = "AccessToken")
	@ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true)
	@ApiResponse(responseCode = "503", description = "졸업 조회 대기 한도 초과 (GRADUATION_QUERY_BUSY)",
		headers = @Header(name = "Retry-After", description = "재시도까지 권장 대기 시간(초)",
			schema = @Schema(type = "integer", example = "1")),
		content = @Content(mediaType = "application/json", schema = @Schema(implementation = ExceptionResponse.class)))
	List<CompletedCreditResponse> getCompletedCredits(@Parameter(hidden = true) @LoginUser Long userId);
}
