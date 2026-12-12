package com.fmi.domain.place.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fmi.domain.place.data.Place;
import com.fmi.domain.place.data.PlaceDailySchedule;
import com.fmi.domain.place.data.PlaceTimeRange;
import com.fmi.domain.place.data.PlaceUpsertCommand;
import com.fmi.domain.place.data.enums.PlaceBusinessHourType;
import com.fmi.domain.place.data.enums.PlaceType;
import com.fmi.domain.place.exception.PlaceErrorStatus;
import com.fmi.domain.place.repository.PlaceBusinessHourRepository;
import com.fmi.domain.place.repository.PlaceOperationPeriodRepository;
import com.fmi.domain.place.repository.PlaceRepository;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.global.data.EntityStatus;
import com.fmi.support.IntegrationTestSupport;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.services.s3.S3Client;

@DisplayName("PlaceService")
class PlaceServiceTest extends IntegrationTestSupport {

    @Autowired
    private PlaceRepository placeRepository;

    @Autowired
    private PlaceBusinessHourRepository placeBusinessHourRepository;

    @Autowired
    private PlaceOperationPeriodRepository placeOperationPeriodRepository;

    @Autowired
    private PlaceService placeService;

    @Autowired
    private S3Client s3Client;

    @BeforeEach
    void setUp() {
        placeBusinessHourRepository.deleteAll();
        placeRepository.deleteAll();
    }

    @Nested
    @DisplayName("장소를 등록할 때")
    class DescribeCreate {

        @Test
        @DisplayName("장소와 7개 요일 영업시간을 한 transaction으로 저장한다")
        void itSavesPlaceAndWeeklyBusinessHoursInOneTransaction() {
            // given
            List<PlaceDailySchedule> schedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand command = new PlaceUpsertCommand(
                    "성수 카페", "서울 성동구", 37.54, 127.05, "성수역", 320, PlaceType.CAFE, null, null, schedules);

            // when
            Long placeId = placeService.create(
                    command, new MockMultipartFile("thumbnail", "thumbnail.png", "image/png", PNG_IMAGE));

            // then
            Place place = placeRepository.findById(placeId).orElseThrow();
            String thumbnailUrl = place.getThumbnailUrl();
            String thumbnailKey =
                    thumbnailUrl.substring(thumbnailUrl.indexOf("/test-bucket/") + "/test-bucket/".length());
            assertThat(thumbnailKey).startsWith("thumb_");
            assertThat(s3Client.listObjectsV2(
                                    request -> request.bucket("test-bucket").prefix(thumbnailKey))
                            .contents())
                    .hasSize(1);
            assertThat(placeBusinessHourRepository.findAllByPlaceId(placeId)).hasSize(7);
        }

        @Test
        @DisplayName("DB 저장이 실패하면 장소와 영업시간을 롤백한다")
        void itRollsBackPlaceAndBusinessHoursWhenDatabaseSaveFails() {
            // given
            List<PlaceDailySchedule> schedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand command = new PlaceUpsertCommand(
                    "장소 이름 길이 제한을 넘기기 위해 의도적으로 충분히 길게 작성한 성수 카페 이름입니다 초과",
                    "서울 성동구",
                    37.54,
                    127.05,
                    "성수역",
                    320,
                    PlaceType.CAFE,
                    null,
                    null,
                    schedules);

            // when & then
            assertThatThrownBy(() -> placeService.create(
                            command, new MockMultipartFile("thumbnail", "thumbnail.png", "image/png", PNG_IMAGE)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(placeRepository.count()).isZero();
            assertThat(placeBusinessHourRepository.count()).isZero();
        }
    }

    @Nested
    @DisplayName("장소를 수정할 때")
    class DescribeUpdate {

        @Test
        @DisplayName("새 썸네일을 저장하고 영업시간을 교체한다")
        void itStoresNewThumbnailAndReplacesBusinessHours() {
            // given
            List<PlaceDailySchedule> originalSchedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand original = new PlaceUpsertCommand(
                    "성수 카페", "서울 성동구", 37.54, 127.05, "성수역", 320, PlaceType.CAFE, null, null, originalSchedules);
            Long placeId = placeService.create(
                    original, new MockMultipartFile("thumbnail", "old.png", "image/png", PNG_IMAGE));
            List<PlaceDailySchedule> revisedSchedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(11, 0), LocalTime.of(23, 0)))))
                    .toList();
            PlaceUpsertCommand revised = new PlaceUpsertCommand(
                    "수정 카페", "서울 성동구", 37.54, 127.05, "뚝섬역", 120, PlaceType.CAFE, null, null, revisedSchedules);

            String oldThumbnailUrl =
                    placeRepository.findById(placeId).orElseThrow().getThumbnailUrl();

            // when
            placeService.update(
                    placeId, revised, new MockMultipartFile("thumbnail", "new.png", "image/png", PNG_IMAGE));

            // then
            Place place = placeRepository.findById(placeId).orElseThrow();
            assertThat(place.getName()).isEqualTo("수정 카페");
            String newThumbnailUrl = place.getThumbnailUrl();
            String newThumbnailKey =
                    newThumbnailUrl.substring(newThumbnailUrl.indexOf("/test-bucket/") + "/test-bucket/".length());
            assertThat(newThumbnailUrl).isNotEqualTo(oldThumbnailUrl);
            assertThat(s3Client.listObjectsV2(
                                    request -> request.bucket("test-bucket").prefix(newThumbnailKey))
                            .contents())
                    .hasSize(1);
            assertThat(placeBusinessHourRepository.findAllByPlaceId(placeId))
                    .filteredOn(businessHour -> businessHour.isActive())
                    .allMatch(businessHour ->
                            businessHour.getTimeRange().getStartTime().equals(LocalTime.of(11, 0)));
        }

        @Test
        @DisplayName("장소 유형을 바꾸려고 하면 PLACE400-INVALID_REQUEST를 반환한다")
        void itRejectsTypeChange() {
            // given
            List<PlaceDailySchedule> schedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand createCommand = new PlaceUpsertCommand(
                    "성수 카페", "서울 성동구", 37.54, 127.05, "성수역", 320, PlaceType.CAFE, null, null, schedules);
            Long placeId = placeService.create(
                    createCommand, new MockMultipartFile("thumbnail", "old.png", "image/png", PNG_IMAGE));
            PlaceUpsertCommand updateCommand = new PlaceUpsertCommand(
                    "성수 팝업",
                    "서울 성동구",
                    37.54,
                    127.05,
                    "성수역",
                    320,
                    PlaceType.POPUP,
                    LocalDate.of(2026, 9, 10),
                    LocalDate.of(2026, 9, 20),
                    schedules);

            // when & then
            assertThatThrownBy(() -> placeService.update(placeId, updateCommand, null))
                    .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                            .isEqualTo(PlaceErrorStatus.INVALID_REQUEST));
        }

        @Test
        @DisplayName("팝업 운영 기간을 수정하면 기존 행의 식별자를 유지한다")
        void itRevisesExistingPopupOperationPeriod() {
            // given
            List<PlaceDailySchedule> schedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand original = new PlaceUpsertCommand(
                    "성수 팝업",
                    "서울 성동구",
                    37.54,
                    127.05,
                    "성수역",
                    320,
                    PlaceType.POPUP,
                    LocalDate.of(2026, 9, 10),
                    LocalDate.of(2026, 9, 20),
                    schedules);
            Long placeId = placeService.create(
                    original, new MockMultipartFile("thumbnail", "old.png", "image/png", PNG_IMAGE));
            Long operationPeriodId = placeOperationPeriodRepository
                    .findByPlaceId(placeId)
                    .orElseThrow()
                    .getId();
            assertThat(placeOperationPeriodRepository
                            .findByPlaceId(placeId)
                            .orElseThrow()
                            .getClosingAt())
                    .isEqualTo(LocalDateTime.of(2026, 9, 20, 22, 0));
            PlaceUpsertCommand revised = new PlaceUpsertCommand(
                    "성수 팝업",
                    "서울 성동구",
                    37.54,
                    127.05,
                    "성수역",
                    320,
                    PlaceType.POPUP,
                    LocalDate.of(2026, 9, 12),
                    LocalDate.of(2026, 9, 25),
                    schedules);

            // when
            placeService.update(placeId, revised, null);

            // then
            var operationPeriod =
                    placeOperationPeriodRepository.findByPlaceId(placeId).orElseThrow();
            assertThat(operationPeriod.getId()).isEqualTo(operationPeriodId);
            assertThat(operationPeriod.getStartDate()).isEqualTo(LocalDate.of(2026, 9, 12));
            assertThat(operationPeriod.getEndDate()).isEqualTo(LocalDate.of(2026, 9, 25));
            assertThat(operationPeriod.getClosingAt()).isEqualTo(LocalDateTime.of(2026, 9, 25, 22, 0));
        }
    }

    @Nested
    @DisplayName("장소를 삭제하고 복구할 때")
    class DescribeDeleteAndRestore {

        @Test
        @DisplayName("장소 상태와 삭제 시각만 변경한 뒤 다시 활성화한다")
        void itChangesOnlyPlaceStatusAndRestoresIt() {
            // given
            List<PlaceDailySchedule> schedules = Arrays.stream(DayOfWeek.values())
                    .map(day -> new PlaceDailySchedule(
                            day,
                            false,
                            List.of(new PlaceTimeRange(
                                    PlaceBusinessHourType.BUSINESS, LocalTime.of(10, 0), LocalTime.of(22, 0)))))
                    .toList();
            PlaceUpsertCommand command = new PlaceUpsertCommand(
                    "성수 카페", "서울 성동구", 37.54, 127.05, "성수역", 320, PlaceType.CAFE, null, null, schedules);
            Long placeId = placeService.create(
                    command, new MockMultipartFile("thumbnail", "thumbnail.png", "image/png", PNG_IMAGE));

            // when
            placeService.delete(placeId);

            // then
            Place deleted = placeRepository.findById(placeId).orElseThrow();
            assertThat(deleted.getEntityStatus()).isEqualTo(EntityStatus.DELETED);
            assertThat(deleted.getDeletedAt()).isEqualTo(LocalDateTime.of(2026, 9, 10, 12, 0));
            assertThat(placeBusinessHourRepository.findAllByPlaceId(placeId))
                    .allMatch(businessHour -> businessHour.getEntityStatus() == EntityStatus.ACTIVE);

            // when
            placeService.restore(placeId);

            // then
            Place restored = placeRepository.findById(placeId).orElseThrow();
            assertThat(restored.getEntityStatus()).isEqualTo(EntityStatus.ACTIVE);
            assertThat(restored.getDeletedAt()).isNull();
        }

        @Test
        @DisplayName("이미 삭제된 장소를 다시 삭제하면 PLACE409-ALREADY_DELETED를 반환한다")
        void itRejectsDeletingDeletedPlace() {
            // given
            Place place = Place.builder()
                    .name("성수 카페")
                    .address("서울 성동구")
                    .latitude(37.54)
                    .longitude(127.05)
                    .station("성수역")
                    .stationDistanceMeters(320)
                    .type(PlaceType.CAFE)
                    .thumbnailUrl("https://storage.test/thumbnail.png")
                    .build();
            Long placeId = placeRepository.save(place).getId();
            placeService.delete(placeId);

            // when & then
            assertThatThrownBy(() -> placeService.delete(placeId))
                    .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                            .isEqualTo(PlaceErrorStatus.ALREADY_DELETED));
        }

        @Test
        @DisplayName("이미 활성화된 장소를 복구하면 PLACE409-ALREADY_ACTIVE를 반환한다")
        void itRejectsRestoringActivePlace() {
            // given
            Place place = Place.builder()
                    .name("성수 카페")
                    .address("서울 성동구")
                    .latitude(37.54)
                    .longitude(127.05)
                    .station("성수역")
                    .stationDistanceMeters(320)
                    .type(PlaceType.CAFE)
                    .thumbnailUrl("https://storage.test/thumbnail.png")
                    .build();
            Long placeId = placeRepository.save(place).getId();

            // when & then
            assertThatThrownBy(() -> placeService.restore(placeId))
                    .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                            .isEqualTo(PlaceErrorStatus.ALREADY_ACTIVE));
        }

        @Test
        @DisplayName("없는 장소를 삭제하면 PLACE404-NOT_FOUND를 반환한다")
        void itReturnsNotFoundWhenPlaceDoesNotExist() {
            // when & then
            assertThatThrownBy(() -> placeService.delete(Long.MAX_VALUE))
                    .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                            .isEqualTo(PlaceErrorStatus.NOT_FOUND));
        }
    }
}
