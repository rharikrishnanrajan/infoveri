package com.legaldms.dmsbackend.repository;

import com.legaldms.dmsbackend.domain.RolePermission;
import com.legaldms.dmsbackend.domain.enums.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RolePermissionRepository extends JpaRepository<RolePermission, UserRole> {
}
