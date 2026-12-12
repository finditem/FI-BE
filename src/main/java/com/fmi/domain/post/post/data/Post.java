package com.fmi.domain.post.post.data;

import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostStatus;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.user.user.data.User;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.*;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "title", nullable = false, length = 50)
    private String title;

    @Column(name = "address", nullable = false)
    private String address;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "view_cnt")
    private long viewCount;

    // 카운터는 PostRepository의 원자적 UPDATE로만 바꾼다. 엔티티 UPDATE가 동시에 증가한 값을 덮어쓰지 않게 한다.
    @Column(name = "comment_count", nullable = false, insertable = false, updatable = false)
    private long commentCount;

    @Column(name = "favorite_count", nullable = false, insertable = false, updatable = false)
    private long favoriteCount;

    @Column(name = "item_status")
    @Enumerated(EnumType.STRING)
    private PostStatus postStatus;

    @Column(name = "post_type")
    @Enumerated(EnumType.STRING)
    private PostType postType;

    @Enumerated(EnumType.STRING)
    private Category category;

    @Column(name = "content", nullable = false, length = 500)
    private String content;

    @Column(name = "date")
    private LocalDateTime date;

    @Column(name = "radius")
    private Radius radius;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted = false;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    private Post(
            String title,
            String address,
            double latitude,
            double longitude,
            PostType postType,
            Category category,
            String content,
            LocalDateTime date,
            Radius radius,
            User user) {
        this.title = title;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
        this.postType = postType;
        this.category = category;
        this.content = content;
        this.date = date;
        this.radius = radius;
        this.postStatus = PostStatus.SEARCHING;
        this.createdAt = LocalDateTime.now();
        this.user = user;
        this.viewCount = 0;
    }

    public static Post create(
            String title,
            String address,
            double latitude,
            double longitude,
            PostType postType,
            Category category,
            String content,
            LocalDateTime date,
            Radius radius,
            User user) {
        return new Post(title, address, latitude, longitude, postType, category, content, date, radius, user);
    }

    public boolean isNew() {
        return this.createdAt.isAfter(LocalDateTime.now().minusHours(24));
    }

    public void updateRadius(Radius radius) {
        applyIfNotNull(radius, this::setRadius);
        this.updatedAt = LocalDateTime.now();
    }

    public void updatePostStatus(PostStatus postStatus) {
        applyIfNotNull(postStatus, this::setPostStatus);
        this.updatedAt = LocalDateTime.now();
    }

    public void update(
            String title,
            PostStatus postStatus,
            LocalDateTime date,
            String address,
            Double latitude,
            Double longitude,
            String content,
            Radius radius,
            Category category) {

        applyIfNotNull(title, this::setTitle);
        applyIfNotNull(postStatus, this::setPostStatus);
        applyIfNotNull(date, this::setDate);
        applyIfNotNull(address, this::setAddress);
        applyIfNotNull(latitude, this::setLatitude);
        applyIfNotNull(longitude, this::setLongitude);
        applyIfNotNull(content, this::setContent);
        applyIfNotNull(radius, this::setRadius);
        applyIfNotNull(category, this::setCategory);

        this.updatedAt = LocalDateTime.now();
    }

    public String makeSummary() {
        if (Objects.isNull(this.content)) {
            return "";
        }
        return content.length() <= 50 ? content : content.substring(0, 50) + "...";
    }

    public void softDelete() {
        softDelete(LocalDateTime.now());
    }

    public void softDelete(LocalDateTime now) {
        this.deleted = true;
        this.updatedAt = now;
        this.deletedAt = now;
    }

    private <T> void applyIfNotNull(T value, Consumer<T> setter) {
        if (Objects.nonNull(value)) setter.accept(value);
    }
}
