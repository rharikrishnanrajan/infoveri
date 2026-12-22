package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.domain.Department;
import com.legaldms.dmsbackend.repository.DepartmentRepository;
import com.legaldms.dmsbackend.web.dto.CreateDepartmentRequest;
import com.legaldms.dmsbackend.web.dto.DepartmentResponse;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional
public class DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final AuditService auditService;

    public DepartmentService(DepartmentRepository departmentRepository, AuditService auditService) {
        this.departmentRepository = departmentRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<DepartmentResponse> list() {
        return departmentRepository.findAllByOrderByNameAsc().stream()
                .map(DepartmentResponse::from)
                .toList();
    }

    public DepartmentResponse create(CreateDepartmentRequest request,
                                     UUID actorId,
                                     String actorEmail,
                                     String ipAddress) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Department name must not be blank");
        }
        if (departmentRepository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("Department already exists");
        }
        Department department = new Department();
        department.setName(name);
        Department saved = departmentRepository.save(department);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("departmentId", saved.getId().toString());
        details.put("name", saved.getName());
        auditService.log(AuditService.Action.DEPARTMENT_CREATED,
                actorId, actorEmail, saved.getId(), null, details, ipAddress);

        return DepartmentResponse.from(saved);
    }

    public void delete(UUID departmentId, UUID actorId, String actorEmail, String ipAddress) {
        Department department = departmentRepository.findById(departmentId)
                .orElseThrow(() -> new EntityNotFoundException("Department not found"));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("departmentId", department.getId().toString());
        details.put("name", department.getName());

        departmentRepository.delete(department);

        auditService.log(AuditService.Action.DEPARTMENT_DELETED,
                actorId, actorEmail, department.getId(), null, details, ipAddress);
    }
}
