package com.yeogong.demo.banner;

import com.yeogong.demo.banner.port.BannerPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.banner.dto.BannerCreateRequest;
import com.yeogong.demo.banner.dto.BannerListResponse;
import com.yeogong.demo.banner.dto.BannerResponse;
import com.yeogong.demo.banner.dto.BannerUpdateRequest;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.s3file.service.S3Service;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// 홈 하단 배너 캐러셀. Notice(공지) admin CRUD와 동일한 구조를 따른다(전량 교체 update). 삭제는
// 하드 삭제가 아니라 soft delete로 처리한다.
@Service
@RequiredArgsConstructor
public class BannerService {

    private final BannerPort bannerPort;
    private final MemberService memberService;
    private final S3Service s3Service;

    @Transactional
    public void save(BannerCreateRequest request) {
        validateExposurePeriod(request.getExposureStartDate(), request.getExposureEndDate());
        Member writer = memberService.securityMemberRead();
        bannerPort.save(new Banner(writer, request.getImageUrl(), request.getLinkUrl(),
                request.getExposureStartDate(), request.getExposureEndDate(),
                request.getTitle(), request.getContent()));
    }

    public BannerListResponse getAdminList() {
        List<BannerResponse> data = bannerPort.findAllByDeletedFalseOrderByExposureEndDateAsc().stream()
                .map(BannerResponse::from)
                .toList();
        return new BannerListResponse(data);
    }

    public BannerResponse getDetail(Long id) {
        return BannerResponse.from(findByIdOrThrow(id));
    }

    public BannerListResponse getPublicList() {
        LocalDateTime now = LocalDateTime.now();
        List<BannerResponse> data = bannerPort
                .findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(now, now)
                .stream()
                .map(BannerResponse::from)
                .toList();
        return new BannerListResponse(data);
    }

    @Transactional
    public void update(Long id, BannerUpdateRequest request) {
        Banner banner = findByIdOrThrow(id);
        banner.update(request.getImageUrl(), request.getLinkUrl(), request.getExposureStartDate(),
                request.getExposureEndDate(), request.getTitle(), request.getContent());
    }

    // 관리자가 배너를 "즉시 내리는" 행위는 하드 삭제가 아니라 soft delete다.
    // Performance.deletePerformance()가 삭제 시 연관 이미지의 S3File도 함께 정리하는 것과 동일하게,
    // 배너가 내려가면 그 이미지도 더 이상 쓰이지 않으므로 S3File 쪽도 soft-delete로 정리한다
    // (실제 R2 오브젝트를 지우지는 않음 — S3Service.deleteS3File과 동일한 정책).
    @Transactional
    public void delete(Long id) {
        bannerPort.findByIdAndDeletedFalse(id).ifPresent(banner -> {
            banner.markDeleted();
            s3Service.deleteS3File(banner.getImageUrl());
        });
    }

    // "등록 과정에서" 노출 시작/종료 시간의 대소관계와 등록 시점보다 늦은
    // 시각인지를 검증한다(등록 시에만 적용 — update()에는 걸지 않는다. 이미 노출 중인 배너의
    // exposureStartDate는 과거로 고정돼 있는 게 정상이라, 링크/이미지 오타만 고치는 수정까지 이
    // 검증에 걸리면 이미 시작된 캠페인을 수정할 방법이 없어진다).
    private void validateExposurePeriod(LocalDateTime exposureStartDate, LocalDateTime exposureEndDate) {
        if (!exposureStartDate.isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("노출 시작 일시는 등록 시점보다 늦은 시각이어야 합니다: exposureStartDate=" + exposureStartDate);
        }
        if (!exposureEndDate.isAfter(exposureStartDate)) {
            throw new IllegalArgumentException(
                    "노출 종료 일시는 노출 시작 일시 이후여야 합니다: exposureStartDate=" + exposureStartDate
                            + ", exposureEndDate=" + exposureEndDate);
        }
    }

    private Banner findByIdOrThrow(Long id) {
        return bannerPort.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 배너: " + id));
    }
}
