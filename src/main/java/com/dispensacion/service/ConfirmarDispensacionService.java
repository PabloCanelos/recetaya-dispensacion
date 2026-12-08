package com.dispensacion.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import com.dispensacion.entity.DetalleDispensacionEntity;
import com.dispensacion.entity.DispensacionEntity;
import com.dispensacion.repository.DispensacionRepository;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConfirmarDispensacionService {
    static final String PENDIENTE = "PENDIENTE";
    static final String COMPLETADA = "COMPLETADA";
    private static final String DISPENSADA = "DISPENSADA";
    private static final String STOCK_RESERVADO = "STOCK_RESERVADO";
    private final DispensacionRepository repository;
    private final FlujoClinicoClient client;

    ConfirmarDispensacionService(DispensacionRepository repository, FlujoClinicoClient client) {
        this.repository = repository;
        this.client = client;
    }

    public Resultado confirmar(Long idReceta, Long actor) {
        if (idReceta == null || idReceta <= 0 || idReceta > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "idReceta inválido");
        }
        if (actor == null || actor <= 0 || actor > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad de farmacia requerida");
        }

        DispensacionEntity operacion = repository.findFirstByIdReceta(idReceta).orElse(null);
        boolean nueva = false;
        if (operacion == null) {
            try {
                operacion = repository.saveAndFlush(preparar(idReceta, actor));
                nueva = true;
            } catch (DataIntegrityViolationException | ResponseStatusException colision) {
                operacion = repository.findFirstByIdReceta(idReceta).orElseThrow(() -> colision);
            }
        }
        if (operacion.getIdReserva() == null || !actor.equals(operacion.getIdFarmaceutico())) {
            throw conflict("La receta ya está asociada a otra dispensación");
        }
        if (COMPLETADA.equals(operacion.getEstado())) {
            return resultado(operacion, HttpStatus.OK, COMPLETADA);
        }

        try {
            confirmarInventario(operacion);
            confirmarReceta(idReceta);
            repository.completarSiPendiente(operacion.getIdDispensacion(), PENDIENTE, COMPLETADA);
        } catch (RestClientException | DataAccessException error) {
            return resultado(operacion, HttpStatus.ACCEPTED, PENDIENTE);
        }
        return resultado(operacion, nueva ? HttpStatus.CREATED : HttpStatus.OK, COMPLETADA);
    }

    private DispensacionEntity preparar(Long idReceta, Long actor) {
        FlujoClinicoClient.Receta receta;
        FlujoClinicoClient.Reserva reserva;
        try {
            receta = client.receta(idReceta);
            reserva = client.reservaPorReceta(idReceta);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404) {
                throw conflict("No hay receta y reserva compatibles");
            }
            throw unavailable();
        } catch (RestClientException error) {
            throw unavailable();
        }
        if (receta == null || reserva == null || !idReceta.equals(receta.id())
                || !STOCK_RESERVADO.equals(receta.estado()) || !"ACTIVA".equals(reserva.estado())
                || !idReceta.equals(reserva.idReceta()) || reserva.idReserva() == null
                || reserva.idReserva() <= 0 || receta.idSucursal() == null
                || !receta.idSucursal().equals(reserva.idSucursal()) || reserva.detalles() == null
                || reserva.detalles().size() != 1 || !reserva.detalles().equals(receta.detalles())) {
            throw conflict("La receta no tiene una reserva activa compatible");
        }
        var reservado = reserva.detalles().getFirst();
        if (reservado == null || reservado.idMedicamento() == null || reservado.idMedicamento() <= 0
                || reservado.cantidad() == null || reservado.cantidad() <= 0) {
            throw conflict("El detalle de reserva no es válido");
        }
        var operacion = new DispensacionEntity();
        operacion.setIdReceta(idReceta);
        operacion.setIdReserva(reserva.idReserva());
        operacion.setIdFarmaceutico(actor);
        operacion.setFechaDispensacion(LocalDateTime.now());
        operacion.setEstado(PENDIENTE);
        var detalle = new DetalleDispensacionEntity();
        detalle.setDispensacion(operacion);
        detalle.setIdMedicamento(reservado.idMedicamento());
        detalle.setCantidad(reservado.cantidad());
        operacion.getDetalles().add(detalle);
        return operacion;
    }

    private void confirmarInventario(DispensacionEntity operacion) {
        long id = operacion.getIdReserva();
        var reserva = client.reserva(id);
        verificarReserva(operacion, reserva);
        if (DISPENSADA.equals(reserva.estado())) {
            return;
        }
        if (!"ACTIVA".equals(reserva.estado())) {
            throw conflict("La reserva ya no está activa");
        }
        try {
            client.dispensar(id);
        } catch (RestClientException error) {
            reserva = client.reserva(id);
            verificarReserva(operacion, reserva);
            if (!DISPENSADA.equals(reserva.estado())) {
                throw error;
            }
        }
    }

    private void verificarReserva(DispensacionEntity operacion, FlujoClinicoClient.Reserva reserva) {
        var detalles = operacion.getDetalles().stream()
                .map(d -> new FlujoClinicoClient.Detalle(d.getIdMedicamento(), d.getCantidad())).toList();
        if (reserva == null || !Objects.equals(operacion.getIdReserva(), reserva.idReserva())
                || !Objects.equals(operacion.getIdReceta(), reserva.idReceta())
                || !detalles.equals(reserva.detalles())) {
            throw conflict("La reserva no coincide con la dispensación pendiente");
        }
    }

    private void confirmarReceta(long id) {
        var receta = client.receta(id);
        if (receta != null && DISPENSADA.equals(receta.estado())) {
            return;
        }
        if (receta == null || !STOCK_RESERVADO.equals(receta.estado())) {
            throw conflict("La receta no admite la confirmación de dispensación");
        }
        try {
            client.actualizarReceta(id);
        } catch (RestClientException error) {
            var confirmada = client.receta(id);
            if (confirmada == null || !DISPENSADA.equals(confirmada.estado())) {
                throw error;
            }
        }
    }

    private static Resultado resultado(DispensacionEntity entity, HttpStatus status, String estado) {
        var detalles = entity.getDetalles().stream()
                .map(d -> new Medicamento(d.getIdMedicamento(), d.getCantidad())).toList();
        return new Resultado(status, new Comprobante(entity.getIdDispensacion(), entity.getIdReceta(),
                entity.getIdReserva(), entity.getIdFarmaceutico(), estado, detalles));
    }

    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Servicios clínicos temporalmente indisponibles");
    }

    public record Resultado(HttpStatus status, Comprobante comprobante) {}
    public record Comprobante(Long idDispensacion, Long idReceta, Long idReserva, Long idFarmaceutico,
                              String estado, List<Medicamento> detalles) {}
    public record Medicamento(Long idMedicamento, Integer cantidad) {}
}
