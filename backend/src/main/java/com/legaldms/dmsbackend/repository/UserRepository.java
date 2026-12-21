package com.legaldms.dmsbackend.repository;

import com.legaldms.dmsbackend.domain.User;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import com.legaldms.dmsbackend.domain.enums.UserStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    @EntityGraph(attributePaths = "department")
    Optional<User> findByEmailIgnoreCase(String email);

    @EntityGraph(attributePaths = "department")
    Optional<User> findByBadgeId(String badgeId);

    @EntityGraph(attributePaths = "department")
    Optional<User> findByEmailIgnoreCaseOrBadgeId(String email, String badgeId);

    @EntityGraph(attributePaths = "department")
    Optional<User> findWithDepartmentById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByBadgeId(String badgeId);

    long countByRoleAndStatus(UserRole role, UserStatus status);

    @EntityGraph(attributePaths = "department")
    List<User> findByRole(UserRole role);

    @EntityGraph(attributePaths = "department")
    List<User> findByStatus(UserStatus status);

    @EntityGraph(attributePaths = "department")
    Page<User> findByFullNameContainingIgnoreCaseOrEmailContainingIgnoreCaseOrBadgeIdContainingIgnoreCase(
            String fullName, String email, String badgeId, Pageable pageable);

    @EntityGraph(attributePaths = "department")
    List<User> findByFullNameContainingIgnoreCaseAndRole(String fullName, UserRole role);
}
