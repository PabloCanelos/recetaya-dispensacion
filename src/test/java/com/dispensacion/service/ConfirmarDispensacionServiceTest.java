package com.dispensacion.service;

import com.dispensacion.entity.DispensacionEntity;
import com.dispensacion.repository.DispensacionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConfirmarDispensacionServiceTest {
    private final DispensacionRepository db = mock(DispensacionRepository.class);
    private final FlujoClinicoClient client = mock(FlujoClinicoClient.class);
    private final ConfirmarDispensacionService service = new ConfirmarDispensacionService(db, client);
    private final List<FlujoClinicoClient.Detalle> detalle = List.of(new FlujoClinicoClient.Detalle(8L, 1));
    private DispensacionEntity guardada;

    @BeforeEach
    void preparar() {
        when(db.findFirstByIdReceta(3L)).thenAnswer(ignored -> Optional.ofNullable(guardada));
        when(db.saveAndFlush(any())).thenAnswer(invocation -> {
            guardada = invocation.getArgument(0);
            guardada.setIdDispensacion(2L);
            return guardada;
        });
        when(db.completarSiPendiente(2L,"PENDIENTE","COMPLETADA")).thenAnswer(ignored -> {
            guardada.setEstado("COMPLETADA");
            return 1;
        });
        when(client.receta(3L)).thenReturn(receta("STOCK_RESERVADO"));
        when(client.reservaPorReceta(3L)).thenReturn(reserva("ACTIVA"));
        when(client.reserva(9L)).thenReturn(reserva("ACTIVA"));
    }

    @Test
    void confirmaYReutilizaElMismoComprobanteSinDescontarDosVeces() {
        var first=service.confirmar(3L,4L);
        var second=service.confirmar(3L,4L);
        assertEquals(HttpStatus.CREATED,first.status());
        assertEquals(HttpStatus.OK,second.status());
        assertEquals(first.comprobante(),second.comprobante());
        assertEquals(4L,first.comprobante().idFarmaceutico());
        verify(client,times(1)).dispensar(9L);
        verify(client,times(1)).actualizarReceta(3L);
    }

    @Test
    void recuperaSiElPatchFallaDespuesDeConfirmarElStock() {
        doThrow(new ResourceAccessException("timeout")).doNothing().when(client).actualizarReceta(3L);
        assertEquals(HttpStatus.ACCEPTED,service.confirmar(3L,4L).status());
        when(client.reserva(9L)).thenReturn(reserva("DISPENSADA"));
        assertEquals(HttpStatus.OK,service.confirmar(3L,4L).status());
        verify(client,times(1)).dispensar(9L);
    }

    @Test
    void consultaElEstadoSiSePierdeRespuestaDeInventario() {
        when(client.reserva(9L)).thenReturn(reserva("ACTIVA"),reserva("DISPENSADA"));
        doThrow(new ResourceAccessException("timeout")).when(client).dispensar(9L);
        assertEquals(HttpStatus.CREATED,service.confirmar(3L,4L).status());
        verify(client,times(1)).dispensar(9L);
    }

    @Test
    void recuperaSiFallaLaPersistenciaFinal() {
        doThrow(new DataIntegrityViolationException("temporal")).doReturn(1)
                .when(db).completarSiPendiente(2L,"PENDIENTE","COMPLETADA");
        assertEquals(HttpStatus.ACCEPTED,service.confirmar(3L,4L).status());
        when(client.reserva(9L)).thenReturn(reserva("DISPENSADA"));
        when(client.receta(3L)).thenReturn(receta("DISPENSADA"));
        assertEquals(HttpStatus.OK,service.confirmar(3L,4L).status());
        verify(client,times(1)).dispensar(9L);
        verify(client,times(1)).actualizarReceta(3L);
    }

    @Test
    void recuperaLaFilaGanadoraSiDosAltasCompiten() {
        doAnswer(invocation -> {
            guardada = invocation.getArgument(0);
            guardada.setIdDispensacion(2L);
            throw new DataIntegrityViolationException("unicidad");
        }).when(db).saveAndFlush(any());
        assertEquals(HttpStatus.OK,service.confirmar(3L,4L).status());
        verify(client,times(1)).dispensar(9L);
    }

    @Test
    void rechazaUnaRecetaIncompatibleAntesDeEscribir() {
        when(client.receta(3L)).thenReturn(receta("PENDIENTE_RESERVA"));
        var error=assertThrows(ResponseStatusException.class, () -> service.confirmar(3L,4L));
        assertEquals(HttpStatus.CONFLICT,error.getStatusCode());
        verify(db,never()).saveAndFlush(any());
        verify(client,never()).dispensar(anyLong());
    }

    @Test
    void rechazaUnActorDistintoParaElMismoRegistro() {
        service.confirmar(3L,4L);
        var error=assertThrows(ResponseStatusException.class, () -> service.confirmar(3L,5L));
        assertEquals(HttpStatus.CONFLICT,error.getStatusCode());
        verify(client,times(1)).dispensar(9L);
    }

    private FlujoClinicoClient.Receta receta(String estado) {
        return new FlujoClinicoClient.Receta(3L,7L,estado,detalle);
    }

    private FlujoClinicoClient.Reserva reserva(String estado) {
        return new FlujoClinicoClient.Reserva(9L,3L,7L,estado,detalle);
    }
}
