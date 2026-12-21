-- DEV-55(2025-03-21)에서 College 전공명 목록을 학교 개편 명칭으로 바꿨지만
-- 그 전에 저장된 user 전공명은 옮기지 않아, 옛 명칭 사용자는 소속 단과대를 찾지 못해
-- 졸업 계산이 실패한다. 2025-03-21 이후 성적표에는 새 명칭만 찍히므로 1:1로 옮긴다.
--
-- 운영 Flyway 계정에는 DROP 권한이 없어(docs/DEV-121_CACHE_DEPLOYMENT.md) 대응표 테이블을
-- 만들지 않고 UPDATE 하나로 처리한다. 바뀐 사용자는 revision을 올려 이전 계산 결과가
-- 재사용되지 않게 한다.

UPDATE `user`
SET major = CASE major
        WHEN '국어국문학과' THEN '국어국문학전공'
        WHEN '영어영문학과' THEN '영어영문학전공'
        WHEN '중어중문학과' THEN '중어중문학전공'
        WHEN '일어일문학과' THEN '일어일문학전공'
        WHEN '문헌정보학과' THEN '문헌정보학전공'
        WHEN '아랍지역학과' THEN '아랍지역학전공'
        WHEN '행정학과' THEN '행정학전공'
        WHEN '경제학과' THEN '경제학전공'
        WHEN '정치외교학과' THEN '정치외교학전공'
        WHEN '디지털미디어학과' THEN '디지털미디어학부'
        WHEN '아동학과' THEN '아동학전공'
        WHEN '청소년지도학과' THEN '청소년지도학전공'
        WHEN '경영학과' THEN '경영학전공'
        ELSE major
    END,
    dual_major = CASE dual_major
        WHEN '국어국문학과' THEN '국어국문학전공'
        WHEN '영어영문학과' THEN '영어영문학전공'
        WHEN '중어중문학과' THEN '중어중문학전공'
        WHEN '일어일문학과' THEN '일어일문학전공'
        WHEN '문헌정보학과' THEN '문헌정보학전공'
        WHEN '아랍지역학과' THEN '아랍지역학전공'
        WHEN '행정학과' THEN '행정학전공'
        WHEN '경제학과' THEN '경제학전공'
        WHEN '정치외교학과' THEN '정치외교학전공'
        WHEN '디지털미디어학과' THEN '디지털미디어학부'
        WHEN '아동학과' THEN '아동학전공'
        WHEN '청소년지도학과' THEN '청소년지도학전공'
        WHEN '경영학과' THEN '경영학전공'
        ELSE dual_major
    END,
    sub_major = CASE sub_major
        WHEN '국어국문학과' THEN '국어국문학전공'
        WHEN '영어영문학과' THEN '영어영문학전공'
        WHEN '중어중문학과' THEN '중어중문학전공'
        WHEN '일어일문학과' THEN '일어일문학전공'
        WHEN '문헌정보학과' THEN '문헌정보학전공'
        WHEN '아랍지역학과' THEN '아랍지역학전공'
        WHEN '행정학과' THEN '행정학전공'
        WHEN '경제학과' THEN '경제학전공'
        WHEN '정치외교학과' THEN '정치외교학전공'
        WHEN '디지털미디어학과' THEN '디지털미디어학부'
        WHEN '아동학과' THEN '아동학전공'
        WHEN '청소년지도학과' THEN '청소년지도학전공'
        WHEN '경영학과' THEN '경영학전공'
        ELSE sub_major
    END,
    taken_lecture_revision = taken_lecture_revision + 1
WHERE major IN ('국어국문학과', '영어영문학과', '중어중문학과', '일어일문학과', '문헌정보학과', '아랍지역학과',
                '행정학과', '경제학과', '정치외교학과', '디지털미디어학과', '아동학과', '청소년지도학과', '경영학과')
   OR dual_major IN ('국어국문학과', '영어영문학과', '중어중문학과', '일어일문학과', '문헌정보학과', '아랍지역학과',
                     '행정학과', '경제학과', '정치외교학과', '디지털미디어학과', '아동학과', '청소년지도학과', '경영학과')
   OR sub_major IN ('국어국문학과', '영어영문학과', '중어중문학과', '일어일문학과', '문헌정보학과', '아랍지역학과',
                    '행정학과', '경제학과', '정치외교학과', '디지털미디어학과', '아동학과', '청소년지도학과', '경영학과');
