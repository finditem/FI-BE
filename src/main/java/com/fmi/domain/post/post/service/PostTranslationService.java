package com.fmi.domain.post.post.service;

import com.fmi.domain.post.post.converter.util.PostTranslationConverter;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostTranslation;
import com.fmi.domain.post.post.repository.PostTranslationRepository;
import com.fmi.domain.post.post.web.dto.response.PostTranslationResponse;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.LanguageCode;
import com.fmi.domain.user.user.service.UserQueryService;
import com.fmi.external.translation.client.TranslationClient;
import com.fmi.external.translation.util.TranslationTextNormalizer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PostTranslationService {

    private static final LanguageCode DEFAULT_LANGUAGE = LanguageCode.KO;

    private final PostTranslationRepository postTranslationRepository;
    private final PostQueryService postQueryService;
    private final TranslationClient translationClient;
    private final UserQueryService userQueryService;

    // DeepL 응답을 기다리는 동안 DB 커넥션을 잡지 않도록 transaction을 열지 않는다.
    // 조회, 삭제와 저장은 각 Repository 호출의 transaction에서 짧게 끝난다.
    public PostTranslationResponse getOrTranslate(Long postId, UserDetails userDetails) {
        LanguageCode targetLanguage = resolveTargetLanguage(userDetails);
        Post post = postQueryService.findById(postId);
        String sourceContentHash = contentHash(post);

        Optional<PostTranslation> cached =
                postTranslationRepository.findByPost_IdAndLanguageCode(post.getId(), targetLanguage);
        if (cached.isPresent() && Objects.equals(cached.get().getSourceContentHash(), sourceContentHash)) {
            return PostTranslationConverter.translate(cached.get());
        }
        // 번역 중 게시글이 수정되면 수정 전 원문의 번역이 저장될 수 있어 원문 hash가 다르면 다시 번역한다.
        // 다른 요청이 같은 번역을 먼저 지울 수 있으므로 삭제 행 수를 검사하지 않는 일괄 삭제를 사용한다.
        cached.ifPresent(stale -> postTranslationRepository.deleteAllByIdInBatch(List.of(stale.getId())));

        return translateAndCache(post, targetLanguage, sourceContentHash);
    }

    private LanguageCode resolveTargetLanguage(UserDetails userDetails) {
        if (userDetails == null) {
            return DEFAULT_LANGUAGE;
        }

        User viewer = userQueryService.findUser(userDetails.getUsername());
        return resolveLanguage(viewer.getPreferredLanguage());
    }

    private LanguageCode resolveLanguage(LanguageCode preferredLanguage) {
        return preferredLanguage == null ? DEFAULT_LANGUAGE : preferredLanguage;
    }

    @Transactional
    public void invalidateStaleTranslations(Post post) {
        String currentHash = contentHash(post);
        // 번역 조회 요청이 같은 옛 번역을 먼저 지울 수 있으므로 삭제 행 수를 검사하지 않는 일괄 삭제를 사용한다.
        List<Long> staleIds = postTranslationRepository.findAllByPost_Id(post.getId()).stream()
                .filter(translation -> !Objects.equals(translation.getSourceContentHash(), currentHash))
                .map(PostTranslation::getId)
                .toList();
        if (!staleIds.isEmpty()) {
            postTranslationRepository.deleteAllByIdInBatch(staleIds);
        }
    }

    private PostTranslationResponse translateAndCache(
            Post post, LanguageCode targetLanguage, String sourceContentHash) {
        String translatedTitle = translationClient.translate(post.getTitle(), targetLanguage);
        String translatedContent = translationClient.translate(post.getContent(), targetLanguage);

        PostTranslation translation =
                PostTranslation.create(post, targetLanguage, translatedTitle, translatedContent, sourceContentHash);
        try {
            postTranslationRepository.save(translation);
        } catch (DataIntegrityViolationException e) {
            // 동시 요청이 같은 번역을 먼저 저장했으면 이 요청의 결과를 그대로 반환한다.
            // 그 외의 제약 위반(번역문 길이 초과 등)은 그대로 던진다.
            if (postTranslationRepository
                    .findByPost_IdAndLanguageCode(post.getId(), targetLanguage)
                    .isEmpty()) {
                throw e;
            }
        }

        return PostTranslationConverter.translate(translation);
    }

    private String contentHash(Post post) {
        String normalizedTitle = TranslationTextNormalizer.normalize(post.getTitle());
        String normalizedContent = TranslationTextNormalizer.normalize(post.getContent());

        String hashSource = "title:"
                + normalizedTitle.length()
                + ":"
                + normalizedTitle
                + "|content:"
                + normalizedContent.length()
                + ":"
                + normalizedContent;

        return TranslationTextNormalizer.hash(hashSource);
    }
}
