package com.plzgraduate.myongjigraduatebe.takenlecture.infrastructure.adapter.persistence;

import com.plzgraduate.myongjigraduatebe.lecture.api.dto.response.PopularLecturesInitResponse;
import com.plzgraduate.myongjigraduatebe.lecture.application.port.PopularLecturePort;
import com.plzgraduate.myongjigraduatebe.lecture.application.usecase.dto.PopularLectureDto;
import com.plzgraduate.myongjigraduatebe.lecture.domain.model.PopularLectureCategory;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.LectureCategoryResolver;
import com.plzgraduate.myongjigraduatebe.takenlecture.infrastructure.adapter.persistence.entity.QTakenLectureJpaEntity;
import com.plzgraduate.myongjigraduatebe.lecturedetail.infrastructure.adapter.persistence.entity.QLectureReviewJpaEntity;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.entity.QCoreCultureJpaEntity;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.entity.QCommonCultureJpaEntity;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.entity.QBasicAcademicalCultureLectureJpaEntity;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.entity.QMajorLectureJpaEntity;
import com.plzgraduate.myongjigraduatebe.user.domain.model.College;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.querydsl.jpa.impl.JPAQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;


import java.util.*;
import java.util.stream.Collectors;


@Repository
@RequiredArgsConstructor
public class TakenLectureRepositoryImpl implements PopularLecturePort {

    private static final QTakenLectureJpaEntity takenLecture = QTakenLectureJpaEntity.takenLectureJpaEntity;

    private final JPAQueryFactory jpaQueryFactory;
    private final LectureCategoryResolver categoryResolver;

    @Override
    public List<PopularLectureDto> getPopularLecturesByTotalCount() {
        // 평점을 과목마다 상관 서브쿼리로 구하면 과목 수만큼 강의평 테이블을 다시 읽는다.
        // 수강 인원과 평점을 각각 한 번씩 집계한 뒤 과목명으로 합친다.
        List<Tuple> rows = fetchTakenCountRanking();
        Map<String, Double> averageRatings = findAverageRatingsBySubject(
                rows.stream().map(tuple -> tuple.get(takenLecture.lecture.name)).toList());
        return categoryResolver.attachWithoutContext(
                rows.stream().map(tuple -> toRankingDto(tuple, averageRatings)).toList());
    }

    @Override
    public List<PopularLectureDto> getLectureRankingByTakenCount() {
        // 시간표 추천처럼 순위만 필요한 곳은 평점을 계산하지 않는다.
        return categoryResolver.attachWithoutContext(
                fetchTakenCountRanking().stream().map(tuple -> toRankingDto(tuple, Map.of())).toList());
    }

    private List<Tuple> fetchTakenCountRanking() {
        NumberExpression<Long> countExp = takenLecture.id.count();
        return jpaQueryFactory
                .select(
                        takenLecture.lecture.id,
                        takenLecture.lecture.name,
                        takenLecture.lecture.credit,
                        countExp
                )
                .from(takenLecture)
                .groupBy(takenLecture.lecture.id, takenLecture.lecture.name, takenLecture.lecture.credit)
                .orderBy(countExp.desc(), takenLecture.lecture.id.desc())
                .fetch();
    }

    private PopularLectureDto toRankingDto(Tuple tuple, Map<String, Double> averageRatings) {
        String id = tuple.get(takenLecture.lecture.id);
        String name = tuple.get(takenLecture.lecture.name);
        Integer credit = tuple.get(takenLecture.lecture.credit);
        Long total = tuple.get(takenLecture.id.count());

        int creditVal = (credit == null) ? 0 : credit;
        long totalVal = (total == null) ? 0L : total;
        double avgVal = averageRatings.getOrDefault(name, 0.0);
        return PopularLectureDto.ofWithAverage(id, name, creditVal, totalVal, null, avgVal);
    }

    private Map<String, Double> findAverageRatingsBySubject(Collection<String> subjects) {
        List<String> distinctSubjects = subjects.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctSubjects.isEmpty()) {
            return Map.of();
        }
        QLectureReviewJpaEntity review = QLectureReviewJpaEntity.lectureReviewJpaEntity;
        NumberExpression<Double> avgExp = review.rating.avg();
        Map<String, Double> averages = new HashMap<>();
        jpaQueryFactory
                .select(review.subject, avgExp)
                .from(review)
                .where(review.subject.in(distinctSubjects))
                .groupBy(review.subject)
                .fetch()
                .forEach(tuple -> {
                    Double avg = tuple.get(avgExp);
                    if (avg != null) {
                        averages.put(tuple.get(review.subject), avg);
                    }
                });
        return averages;
    }



    @Override
    public List<PopularLectureDto> getLecturesByCategory(
            String major, int entryYear, PopularLectureCategory category, int limit, String cursor) {
        List<Tuple> rows = fetchPopularByCategoryWithKeyset(category, major, entryYear, limit, cursor);
        // Use DISTINCT to avoid inflated counts due to category mapping joins
        NumberExpression<Long> countExp = takenLecture.id.countDistinct();
        Map<String, Double> averageRatings = findAverageRatingsBySubject(
                rows.stream().map(tuple -> tuple.get(takenLecture.lecture.name)).toList());
        return rows.stream().map(t -> toDto(t, countExp, category, averageRatings)).toList();
    }


    private record Cursor(long total, String lectureId) {
    }

    private Cursor parseCursor(String raw) {
        if (raw == null || raw.isBlank()) return null;
        int idx = raw.indexOf(':');
        if (idx < 0) {
            // id-only cursor (new format)
            return new Cursor(-1L, raw);
        }
        try {
            long total = Long.parseLong(raw.substring(0, idx));
            String id = raw.substring(idx + 1);
            return new Cursor(total, id);
        } catch (NumberFormatException e) {
            // Fallback to id-only if prefix isn't a number
            return new Cursor(-1L, raw.substring(idx + 1));
        }
    }

    private List<Tuple> fetchPopularByCategoryWithKeyset(
            PopularLectureCategory category, String major, int entryYear, int limit, String rawCursor
    ) {
        // 강의평을 집계 전에 조인하면 수강 행이 강의평 수만큼 불어난다. 평점은 페이지 과목만 따로 집계한다.
        // Avoid row-multiplication inflating totals when joining category maps
        NumberExpression<Long> countExp = takenLecture.id.countDistinct();

        Cursor c = parseCursor(rawCursor);
        BooleanExpression keysetCond = null;
        if (c != null) {
            if (c.total >= 0) {
                // legacy composite cursor: total:id
                keysetCond = countExp.lt(c.total)
                        .or(countExp.eq(c.total).and(takenLecture.lecture.id.lt(c.lectureId)));
            } else {
                // id-only cursor: use secondary order key
                keysetCond = takenLecture.lecture.id.lt(c.lectureId);
            }
        }

        JPAQuery<Tuple> query = jpaQueryFactory
                .select(
                        takenLecture.lecture.id,
                        takenLecture.lecture.name,
                        takenLecture.lecture.credit,
                        countExp
                )
                .from(takenLecture);

        applyCategoryJoin(category, major, entryYear, query);

        query.groupBy(takenLecture.lecture.id, takenLecture.lecture.name, takenLecture.lecture.credit);
        if (keysetCond != null) {
            query.having(keysetCond);
        }

        return query
                .orderBy(countExp.desc(), takenLecture.lecture.id.desc())
                .limit(limit + 1L)
                .fetch();
    }

    private void applyCategoryJoin(PopularLectureCategory category, String major, int entryYear, JPAQuery<Tuple> query) {
        QCoreCultureJpaEntity core = QCoreCultureJpaEntity.coreCultureJpaEntity;
        QCommonCultureJpaEntity common = QCommonCultureJpaEntity.commonCultureJpaEntity;
        QBasicAcademicalCultureLectureJpaEntity bac = QBasicAcademicalCultureLectureJpaEntity.basicAcademicalCultureLectureJpaEntity;
        QMajorLectureJpaEntity majorMap = QMajorLectureJpaEntity.majorLectureJpaEntity;

        switch (category) {
            case CORE_CULTURE -> query.join(core).on(
                    core.lectureJpaEntity.id.eq(takenLecture.lecture.id)
                            .and(core.startEntryYear.loe(entryYear))
                            .and(core.endEntryYear.goe(entryYear))
            );
            case COMMON_CULTURE -> query.join(common).on(
                    common.lectureJpaEntity.id.eq(takenLecture.lecture.id)
                            .and(common.startEntryYear.loe(entryYear))
                            .and(common.endEntryYear.goe(entryYear))
            );
            case BASIC_ACADEMICAL_CULTURE -> {
                String college = College.findBelongingCollege(major, entryYear).getName();
                query.join(bac).on(
                        bac.lectureJpaEntity.id.eq(takenLecture.lecture.id)
                                .and(bac.college.eq(college))
                );
            }
            case MANDATORY_MAJOR, ELECTIVE_MAJOR -> {
                int mandatory = (category == PopularLectureCategory.MANDATORY_MAJOR) ? 1 : 0;
                query.join(majorMap).on(
                        majorMap.lectureJpaEntity.id.eq(takenLecture.lecture.id)
                                .and(majorMap.major.in(java.util.List.of(major)))
                                .and(majorMap.mandatory.eq(mandatory))
                                .and(majorMap.startEntryYear.loe(entryYear))
                                .and(majorMap.endEntryYear.goe(entryYear))
                );
            }
            default -> throw new IllegalArgumentException("Unsupported category: " + category);
        }
    }

    private PopularLectureDto toDto(Tuple tuple, NumberExpression<Long> countExp, PopularLectureCategory category,
            Map<String, Double> averageRatings) {
        String id = tuple.get(takenLecture.lecture.id);
        String name = tuple.get(takenLecture.lecture.name);
        Integer credit = tuple.get(takenLecture.lecture.credit);
        Long total = tuple.get(countExp);

        int creditVal = (credit == null) ? 0 : credit;
        long totalVal = (total == null) ? 0L : total;
        double avgVal = averageRatings.getOrDefault(name, 0.0);

        return PopularLectureDto.ofWithAverage(id, name, creditVal, totalVal, category, avgVal);
    }

    @Override
    public List<PopularLecturesInitResponse.SectionMeta> getSections(String major, int entryYear) {
        List<PopularLectureDto> allLectures = getPopularLecturesByTotalCount();
        List<PopularLectureDto> withCategory = categoryResolver.attachWithContext(allLectures, major, entryYear);

        Map<PopularLectureCategory, Long> groupedByCategory = withCategory.stream()
                .filter(dto -> dto.getCategoryName() != null)
                .collect(Collectors.groupingBy(PopularLectureDto::getCategoryName, Collectors.counting()));

        // Deterministic order: BASIC -> CORE -> COMMON -> MANDATORY -> ELECTIVE
        return Arrays.stream(PopularLectureCategory.values())
                .filter(c -> c != PopularLectureCategory.ALL)
                .map(c -> PopularLecturesInitResponse.SectionMeta.builder()
                        .categoryName(c)
                        .total(groupedByCategory.getOrDefault(c, 0L))
                        .build())
                .filter(meta -> meta.getTotal() > 0)
                .toList();
    }
}
