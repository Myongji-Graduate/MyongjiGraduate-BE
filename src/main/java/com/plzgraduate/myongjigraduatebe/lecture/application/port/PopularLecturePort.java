package com.plzgraduate.myongjigraduatebe.lecture.application.port;

import com.plzgraduate.myongjigraduatebe.lecture.api.dto.response.PopularLecturesInitResponse;
import com.plzgraduate.myongjigraduatebe.lecture.application.usecase.dto.PopularLectureDto;
import com.plzgraduate.myongjigraduatebe.lecture.domain.model.PopularLectureCategory;

import java.util.List;

public interface PopularLecturePort {
    List<PopularLectureDto> getPopularLecturesByTotalCount();

    /**
     * 수강 기록 수 순위만 필요할 때 쓴다. 평점은 계산하지 않으며 averageRating은 0.0이다.
     */
    List<PopularLectureDto> getLectureRankingByTakenCount();
    List<PopularLectureDto> getLecturesByCategory(String major, int entryYear, PopularLectureCategory category, int limit, String cursor);

    List<PopularLecturesInitResponse.SectionMeta> getSections(String major, int entryYear);
}
