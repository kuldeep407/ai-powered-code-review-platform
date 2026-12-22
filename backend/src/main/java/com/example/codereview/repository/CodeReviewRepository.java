package com.example.codereview.repository;

import com.example.codereview.entity.CodeReview;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CodeReviewRepository extends JpaRepository<CodeReview, Long> {
    List<CodeReview> findByPullRequestIdOrderByRunNumberDescCreatedAtDesc(Long pullRequestId);
    List<CodeReview> findByPullRequestIdOrderByCreatedAtDesc(Long pullRequestId);
    Optional<CodeReview> findFirstByPullRequestIdOrderByRunNumberDescCreatedAtDesc(Long pullRequestId);
    Optional<CodeReview> findFirstByPullRequestIdOrderByCreatedAtDesc(Long pullRequestId);
    List<CodeReview> findByReviewerIdOrderByCreatedAtDesc(Long reviewerId);

    long countByPullRequestId(Long pullRequestId);

    @Query("SELECT COALESCE(MAX(c.runNumber), 0) FROM CodeReview c WHERE c.pullRequest.id = :pullRequestId")
    int findMaxRunNumberByPullRequestId(@Param("pullRequestId") Long pullRequestId);

    @Query("SELECT COUNT(DISTINCT c.pullRequest.id) FROM CodeReview c WHERE c.reviewer.id = :userId")
    long countDistinctPullRequestsReviewedByUserId(@Param("userId") Long userId);

    @Query("""
            SELECT AVG(c.score) FROM CodeReview c
            WHERE c.id IN (
                SELECT MAX(c2.id) FROM CodeReview c2
                WHERE c2.reviewer.id = :userId
                GROUP BY c2.pullRequest.id
            )
            """)
    Double getAverageScoreByUserId(@Param("userId") Long userId);

    long countByReviewerId(Long reviewerId);
}
