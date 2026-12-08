package com.dispensacion.service;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class FlujoClinicoClient {
    private final RestClient recetas;
    private final RestClient inventario;

    FlujoClinicoClient(@Value("${recetaya.recetas-url:http://recetas:8080}") String recetasUrl,
                       @Value("${recetaya.inventario-url:http://inventario:8082}") String inventarioUrl) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(700))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(1000));
        recetas = RestClient.builder().baseUrl(recetasUrl).requestFactory(factory).build();
        inventario = RestClient.builder().baseUrl(inventarioUrl).requestFactory(factory).build();
    }

    Receta receta(long id) {
        return recetas.get().uri("/api/v1/recetas/{id}", id).retrieve().body(Receta.class);
    }

    Reserva reservaPorReceta(long id) {
        return inventario.get().uri("/api/v1/reservas/receta/{id}", id).retrieve().body(Reserva.class);
    }

    Reserva reserva(long id) {
        return inventario.get().uri("/api/v1/reservas/{id}", id).retrieve().body(Reserva.class);
    }

    void dispensar(long id) {
        inventario.put().uri("/api/v1/reservas/{id}/dispensar", id).retrieve().toBodilessEntity();
    }

    void actualizarReceta(long id) {
        recetas.patch().uri("/api/v1/recetas/{id}/estado?estado=DISPENSADA", id)
                .retrieve().toBodilessEntity();
    }

    record Detalle(Long idMedicamento, Integer cantidad) {}
    record Receta(Long id, Long idSucursal, String estado, List<Detalle> detalles) {}
    record Reserva(Long idReserva, Long idReceta, Long idSucursal, String estado, List<Detalle> detalles) {}
}
