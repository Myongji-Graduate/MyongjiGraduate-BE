package com.plzgraduate.myongjigraduatebe.graduation.api;

import com.plzgraduate.myongjigraduatebe.core.exception.ExceptionResponse;
import com.plzgraduate.myongjigraduatebe.core.meta.LoginUser;
import com.plzgraduate.myongjigraduatebe.graduation.api.dto.response.DetailGraduationResultResponse;
import com.plzgraduate.myongjigraduatebe.graduation.domain.model.GraduationCategory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestParam;

@Tag(name = "FindDetailGraduation")
public interface FindDetailGraduationApiPresentation {

	@Operation(summary = "졸업 카테고리 상세 결과 조회", description = "유저의 각 졸업 카테고리 상세 결과를 조회한다.")
	@SecurityRequirement(name = "AccessToken")
	@ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true)
	@ApiResponse(responseCode = "503", description = "졸업 조회 대기 한도 초과 (GRADUATION_QUERY_BUSY)",
		headers = @Header(name = "Retry-After", description = "재시도까지 권장 대기 시간(초)",
			schema = @Schema(type = "integer", example = "1")),
		content = @Content(mediaType = "application/json", schema = @Schema(implementation = ExceptionResponse.class)))
	DetailGraduationResultResponse getDetailGraduation(
		@Parameter(hidden = true) @LoginUser Long userId,
		@RequestParam @Schema(
			type = "string", allowableValues = {
			"COMMON_CULTURE", "CORE_CULTURE", "PRIMARY_MANDATORY_MAJOR", "PRIMARY_ELECTIVE_MAJOR",
			"DUAL_MANDATORY_MAJOR", "DUAL_ELECTIVE_MAJOR", "SUB_MAJOR", "PRIMARY_BASIC_ACADEMICAL_CULTURE",
			"DUAL_BASIC_ACADEMICAL_CULTURE", "NORMAL_CULTURE", "FREE_ELECTIVE", "CHAPEL"
		}
		) GraduationCategory graduationCategory
	);
}
