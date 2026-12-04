package com.epifania.entradas.services;

import com.epifania.entradas.dto.ReservaRequestDTO;
import com.epifania.entradas.exception.ConflictoReservaException;
import com.epifania.entradas.models.Butaca;
import com.epifania.entradas.models.Evento;
import com.epifania.entradas.models.Zona;
import com.epifania.entradas.models.enums.EstadoButaca;
import com.epifania.entradas.repositories.ButacaRepository;
import com.epifania.entradas.repositories.EventoRepository;
import com.epifania.entradas.repositories.ZonaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class ReservaServiceIntegrationTest {

    @Autowired
    private ReservaService reservaService;
    @Autowired
    private EventoRepository eventoRepository;
    @Autowired
    private ZonaRepository zonaRepository;
    @Autowired
    private ButacaRepository butacaRepository;

    private Long butacaDisponibleId;
    private Long eventoId;

    @BeforeEach
    void setUp() {
        butacaRepository.deleteAll();
        zonaRepository.deleteAll();
        eventoRepository.deleteAll();

        Evento evento = eventoRepository.save(Evento.builder()
                .nombre("Evento de prueba")
                .fecha(LocalDate.now().plusMonths(1))
                .activo(true)
                .build());

        eventoId = evento.getId();

        Zona zona = zonaRepository.save(Zona.builder()
                .evento(evento)
                .nombre("Platea baja")
                .precio(25000)
                .color("#f5d742")
                .displayOrder(1)
                .build());

        Butaca butaca = butacaRepository.save(Butaca.builder()
                .zona(zona)
                .fila(1)
                .columna(1)
                .estado(EstadoButaca.DISPONIBLE)
                .build());

        butacaDisponibleId = butaca.getId();
    }

    @Test
    void reservaUnaButacaDisponible() {
        ReservaRequestDTO request = new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Juana Pérez", "30111222", "juana@example.com");

        var resultado = reservaService.crearReserva(request);

        assertEquals(1, resultado.getSeats().size());
        assertEquals(EstadoButaca.RESERVADA, butacaRepository.findById(butacaDisponibleId).orElseThrow().getEstado());
    }

    @Test
    void listarActivasExpiraReservasVencidasSinFallar() {
        var butaca = butacaRepository.findById(butacaDisponibleId).orElseThrow();
        butaca.setEstado(EstadoButaca.RESERVADA);
        butaca.setClienteNombre("Vencido");
        butaca.setReservaHasta(java.time.LocalDateTime.now().minusMinutes(1));
        butacaRepository.save(butaca);

        var activas = reservaService.listarActivas(eventoId);

        assertTrue(activas.stream().noneMatch(r -> r.getId().equals(butacaDisponibleId)));
        assertEquals(EstadoButaca.DISPONIBLE, butacaRepository.findById(butacaDisponibleId).orElseThrow().getEstado());
    }

    @Test
    void noPermiteReservarUnaButacaYaReservada() {
        reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Primero", "1", "primero@example.com"));

        assertThrows(ConflictoReservaException.class, () -> reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Segundo", "2", "segundo@example.com")));
    }

    @Test
    void dosReservasConcurrentesPorLaMismaButaca_soloUnaGana() throws InterruptedException {
        int intentos = 2;
        ExecutorService pool = Executors.newFixedThreadPool(intentos);
        CountDownLatch salida = new CountDownLatch(1);
        CountDownLatch listos = new CountDownLatch(intentos);
        AtomicInteger exitos = new AtomicInteger(0);
        AtomicInteger conflictos = new AtomicInteger(0);

        for (int i = 0; i < intentos; i++) {
            int n = i;
            pool.submit(() -> {
                try {
                    listos.countDown();
                    salida.await();
                    reservaService.crearReserva(new ReservaRequestDTO(
                            List.of(butacaDisponibleId), "Cliente " + n, "dni" + n, "cliente" + n + "@example.com"));
                    exitos.incrementAndGet();
                } catch (ConflictoReservaException e) {
                    conflictos.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        listos.await();
        salida.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));

        assertEquals(1, exitos.get(), "Solo una de las dos reservas concurrentes debería haber ganado");
        assertEquals(1, conflictos.get());
        assertEquals(EstadoButaca.RESERVADA, butacaRepository.findById(butacaDisponibleId).orElseThrow().getEstado());
    }

    @Test
    void unaButacaBloqueadaNoSePuedeReservar() {
        var butaca = butacaRepository.findById(butacaDisponibleId).orElseThrow();
        butaca.setEstado(EstadoButaca.BLOQUEADA);
        butacaRepository.save(butaca);

        var ex = assertThrows(ConflictoReservaException.class, () -> reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com")));

        assertEquals(List.of(butacaDisponibleId), ex.getConflictSeatIds());
        assertEquals(EstadoButaca.BLOQUEADA, butacaRepository.findById(butacaDisponibleId).orElseThrow().getEstado());
    }

    @Test
    void confirmarPagosPasaTodoElGrupoAVendida() {
        reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com"));

        reservaService.confirmarPagos(List.of(butacaDisponibleId));

        var butaca = butacaRepository.findById(butacaDisponibleId).orElseThrow();
        assertEquals(EstadoButaca.VENDIDA, butaca.getEstado());
        assertNull(butaca.getReservaHasta());
        assertEquals("Ana", butaca.getClienteNombre(), "al vender se conservan los datos del comprador");
        assertEquals(1, reservaService.listarVendidas(eventoId).size());
    }

    @Test
    void noSePuedeConfirmarUnaButacaQueNoEstaReservada() {
        assertThrows(IllegalArgumentException.class,
                () -> reservaService.confirmarPagos(List.of(butacaDisponibleId)));
    }

    @Test
    void liberarVuelveLaButacaADisponibleYBorraLosDatosDelCliente() {
        reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com"));
        reservaService.confirmarPagos(List.of(butacaDisponibleId));

        reservaService.liberar(List.of(butacaDisponibleId));

        var butaca = butacaRepository.findById(butacaDisponibleId).orElseThrow();
        assertEquals(EstadoButaca.DISPONIBLE, butaca.getEstado());
        assertNull(butaca.getClienteNombre());
        assertNull(butaca.getClienteDni());
        assertNull(butaca.getClienteEmail());
    }

    @Test
    void noSePuedeLiberarUnaButacaDisponible() {
        assertThrows(IllegalArgumentException.class, () -> reservaService.liberar(List.of(butacaDisponibleId)));
    }

    @Test
    void losListadosDelAdminSoloIncluyenElEventoPedido() {
        reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com"));

        assertEquals(1, reservaService.listarActivas(eventoId).size());
        assertTrue(reservaService.listarActivas(eventoId + 999).isEmpty());

        reservaService.confirmarPagos(List.of(butacaDisponibleId));
        assertEquals(1, reservaService.listarVendidas(eventoId).size());
        assertTrue(reservaService.listarVendidas(eventoId + 999).isEmpty());
    }

    @Test
    void laReservaDevuelveLosSegundosRestantesSinDependerDeZonasHorarias() {
        var resultado = reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com"));

        assertTrue(resultado.getSegundosRestantes() > 29 * 60 && resultado.getSegundosRestantes() <= 30 * 60,
                "debería ser ~30 minutos, fue " + resultado.getSegundosRestantes());
    }

    // -- Control de acceso: ingreso butaca por butaca ------------------------------------

    /** Compra de tres butacas, ya paga. Devuelve los ids (la primera es butacaDisponibleId). */
    private List<Long> compraPagaDeTresButacas() {
        Zona zona = butacaRepository.findById(butacaDisponibleId).orElseThrow().getZona();
        Long b2 = butacaRepository.save(Butaca.builder().zona(zona).fila(1).columna(2).build()).getId();
        Long b3 = butacaRepository.save(Butaca.builder().zona(zona).fila(1).columna(3).build()).getId();
        List<Long> ids = List.of(butacaDisponibleId, b2, b3);
        reservaService.crearReserva(new ReservaRequestDTO(ids, "Ana", "30111222", "ana@example.com"));
        reservaService.confirmarPagos(ids);
        return ids;
    }

    @Test
    void unaCompraPuedeIngresarEnPartesButacaPorButaca() {
        List<Long> ids = compraPagaDeTresButacas();

        // Llegan dos de las tres personas.
        reservaService.marcarIngreso(ids.subList(0, 2));

        var ventas = reservaService.listarVendidas(eventoId);
        assertEquals(2, ventas.stream().filter(v -> v.getIngresoEn() != null).count());
        var pendiente = ventas.stream().filter(v -> v.getId().equals(ids.get(2))).findFirst().orElseThrow();
        assertNull(pendiente.getIngresoEn());

        // La tercera llega más tarde.
        reservaService.marcarIngreso(List.of(ids.get(2)));
        assertTrue(reservaService.listarVendidas(eventoId).stream().allMatch(v -> v.getIngresoEn() != null));
    }

    @Test
    void unaButacaNoPuedeIngresarDosVecesYNoSeMarcaNingunaDelLote() {
        List<Long> ids = compraPagaDeTresButacas();
        reservaService.marcarIngreso(List.of(ids.get(0)));

        ConflictoReservaException ex = assertThrows(ConflictoReservaException.class,
                () -> reservaService.marcarIngreso(ids));

        assertEquals(List.of(ids.get(0)), ex.getConflictSeatIds());
        // Las otras dos no quedaron marcadas: todo o nada.
        assertNull(butacaRepository.findById(ids.get(1)).orElseThrow().getIngresoEn());
        assertNull(butacaRepository.findById(ids.get(2)).orElseThrow().getIngresoEn());
    }

    @Test
    void soloPuedenIngresarButacasVendidas() {
        reservaService.crearReserva(new ReservaRequestDTO(
                List.of(butacaDisponibleId), "Ana", "30111222", "ana@example.com"));

        // Reservada pero sin pagar: no entra.
        assertThrows(IllegalArgumentException.class, () -> reservaService.marcarIngreso(List.of(butacaDisponibleId)));
    }

    @Test
    void sePuedeDeshacerUnIngresoMarcadoPorError() {
        List<Long> ids = compraPagaDeTresButacas();
        reservaService.marcarIngreso(List.of(ids.get(0)));

        reservaService.deshacerIngreso(List.of(ids.get(0)));

        assertNull(butacaRepository.findById(ids.get(0)).orElseThrow().getIngresoEn());
        // Y no se puede deshacer lo que nunca ingresó.
        assertThrows(IllegalArgumentException.class, () -> reservaService.deshacerIngreso(List.of(ids.get(1))));
    }

    @Test
    void anularUnaVentaBorraTambienElIngreso() {
        List<Long> ids = compraPagaDeTresButacas();
        reservaService.marcarIngreso(List.of(ids.get(0)));

        reservaService.liberar(ids);

        assertNull(butacaRepository.findById(ids.get(0)).orElseThrow().getIngresoEn());
    }
}
