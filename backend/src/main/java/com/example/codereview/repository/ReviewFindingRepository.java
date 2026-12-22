package com.example.codereview.repository;

import com.example.codereview.entity.ReviewFinding;
import com.example.codereview.enums.FindingSeverity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReviewFindingRepository extends JpaRepository<ReviewFinding, Long> {
    List<ReviewFinding> findByCodeReviewId(Long codeReviewId);

    @Query("""
            SELECT COUNT(rf) FROM ReviewFinding rf
            WHERE rf.codeReview.id IN (
                SELECT MAX(c.id) FROM CodeReview c
                WHERE c.reviewer.id = :userId
                GROUP BY c.pullRequest.id
            )
            """)
    long countTotalIssuesByUserId(@Param("userId") Long userId);

    @Query("""
            SELECT COUNT(rf) FROM ReviewFinding rf
            WHERE rf.severity = :severity
              AND rf.codeReview.id IN (
                SELECT MAX(c.id) FROM CodeReview c
                WHERE c.reviewer.id = :userId
                GROUP BY c.pullRequest.id
            )
            """)
    long countByUserIdAndSeverity(@Param("userId") Long userId, @Param("severity") FindingSeverity severity);
}
