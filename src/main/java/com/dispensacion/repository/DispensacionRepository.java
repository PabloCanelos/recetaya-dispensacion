package com.dispensacion.repository;

import com.dispensacion.entity.DispensacionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface DispensacionRepository
        extends JpaRepository<DispensacionEntity, Long> {

    List<DispensacionEntity> findByIdReceta(Long idReceta);

    @EntityGraph(attributePaths = "detalles")
    Optional<DispensacionEntity> findFirstByIdReceta(Long idReceta);

    @Transactional
    @Modifying
    @Query("update DispensacionEntity d set d.estado = :completada where d.idDispensacion = :id and d.estado = :pendiente")
    int completarSiPendiente(@Param("id") Long id, @Param("pendiente") String pendiente,
                             @Param("completada") String completada);
}
