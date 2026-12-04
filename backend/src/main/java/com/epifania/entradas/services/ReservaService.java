package com.epifania.entradas.services;

import com.epifania.entradas.dto.ReservaAdminDTO;
import com.epifania.entradas.dto.ReservaRequestDTO;
import com.epifania.entradas.dto.ReservaResponseDTO;
import com.epifania.entradas.dto.ReservaSeatDTO;
import com.epifania.entradas.exception.ConflictoReservaException;
import com.epifania.entradas.exception.RecursoNoEncontradoException;
import com.epifania.entradas.models.Butaca;
import com.epifania.entradas.models.Evento;
import com.epifania.entradas.models.enums.EstadoButaca;
import com.epifania.entradas.repositories.ButacaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReservaService {

    private static final int MINUTOS_HOLD = 30;

    private final ButacaRepository butacaRepository;
    private final EmailService emailService;

    /**
     * Toma un lock pesimista sobre las butacas pedidas antes de chequear su
     * estado, así dos reservas concurrentes por la misma butaca no pueden
     * pasar las dos la validación.
     */
    @Transactional
    public ReservaResponseDTO crearReserva(ReservaRequestDTO request) {
        List<Long> seatIds = request.getSeatIds().stream().distinct().collect(Collectors.toList());

        List<Butaca> butacas = butacaRepository.findAllByIdForUpdate(seatIds);
        if (butacas.size() != seatIds.size()) {
            throw new RecursoNoEncontradoException("Alguna de las butacas no existe");
        }

        LocalDateTime ahora = LocalDateTime.now();
        List<Long> noDisponibles = butacas.stream()
                .filter(b -> !esDisponibleAhora(b, ahora))
                .map(Butaca::getId)
                .collect(Collectors.toList());

        if (!noDisponibles.isEmpty()) {
            throw new ConflictoReservaException(
                    "Alguna de las butacas ya no está disponible. Volvé a cargar el mapa.", noDisponibles);
        }

        LocalDateTime vence = ahora.plusMinutes(MINUTOS_HOLD);
        for (Butaca butaca : butacas) {
            butaca.setEstado(EstadoButaca.RESERVADA);
            butaca.setClienteNombre(request.getNombre().trim());
            butaca.setClienteDni(request.getDni().trim());
            butaca.setClienteEmail(request.getEmail().trim());
            butaca.setReservaHasta(vence);
        }
        butacaRepository.saveAll(butacas);

        List<ReservaSeatDTO> seatDTOs = butacas.stream()
                .sorted(Comparator.comparing(Butaca::getFila).thenComparing(Butaca::getColumna))
                .map(this::toSeatDTO)
                .collect(Collectors.toList());

        Evento evento = butacas.get(0).getZona().getEvento();
        emailService.enviarConfirmacionReserva(request.getEmail().trim(), request.getNombre().trim(), seatDTOs, vence,
                evento.getNombre(), evento.getFecha(), evento.getHora(), evento.getLugar());

        return ReservaResponseDTO.builder()
                .seats(seatDTOs)
                .expiresAt(vence)
                .segundosRestantes(Duration.between(ahora, vence).getSeconds())
                .build();
    }

    /**
     * No es readOnly a propósito: expirarReservasVencidas() se llama como
     * auto-invocación, que en Spring AOP no pasa por el proxy — así que su
     * @Transactional(REQUIRES_NEW) no aplica acá, y el UPDATE necesita que
     * ESTA transacción sea de escritura.
     */
    @Transactional
    public List<ReservaAdminDTO> listarActivas(Long eventoId) {
        expirarReservasVencidas();
        return butacaRepository.findActivasConHold(eventoId, EstadoButaca.RESERVADA, LocalDateTime.now()).stream()
                .map(this::toAdminDTO)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ReservaAdminDTO> listarVendidas(Long eventoId) {
        return butacaRepository.findByEstadoConZona(eventoId, EstadoButaca.VENDIDA).stream()
                .map(this::toAdminDTO)
                .collect(Collectors.toList());
    }

    @Transactional
    public void confirmarPago(Long seatId) {
        confirmarPagos(List.of(seatId));
    }

    /** Pasa a VENDIDA un grupo de butacas reservadas (todas o ninguna). */
    @Transactional
    public void confirmarPagos(List<Long> seatIds) {
        List<Butaca> butacas = obtenerBloqueadas(seatIds);
        for (Butaca butaca : butacas) {
            if (butaca.getEstado() != EstadoButaca.RESERVADA) {
                throw new IllegalArgumentException("La butaca fila " + butaca.getFila()
                        + ", número " + butaca.getColumna() + " no está en estado RESERVADA");
            }
        }
        for (Butaca butaca : butacas) {
            butaca.setEstado(EstadoButaca.VENDIDA);
            butaca.setReservaHasta(null);
        }
        butacaRepository.saveAll(butacas);
    }

    /** Libera butacas reservadas o vendidas (cancelar una reserva o anular una venta). */
    @Transactional
    public void liberar(List<Long> seatIds) {
        List<Butaca> butacas = obtenerBloqueadas(seatIds);
        for (Butaca butaca : butacas) {
            if (butaca.getEstado() != EstadoButaca.RESERVADA && butaca.getEstado() != EstadoButaca.VENDIDA) {
                throw new IllegalArgumentException("La butaca fila " + butaca.getFila()
                        + ", número " + butaca.getColumna() + " no está reservada ni vendida");
            }
        }
        for (Butaca butaca : butacas) {
            limpiar(butaca);
        }
        butacaRepository.saveAll(butacas);
    }

    /**
     * Marca como ingresadas las butacas indicadas (todas o ninguna). Solo se
     * puede ingresar una butaca vendida y una sola vez: si dos personas
     * controlan la puerta a la vez o se intenta entrar dos veces con la misma
     * butaca, la segunda llamada falla con un conflicto que lista cuáles ya
     * habían ingresado.
     */
    @Transactional
    public void marcarIngreso(List<Long> seatIds) {
        List<Butaca> butacas = obtenerBloqueadas(seatIds);
        for (Butaca butaca : butacas) {
            if (butaca.getEstado() != EstadoButaca.VENDIDA) {
                throw new IllegalArgumentException("La butaca fila " + butaca.getFila()
                        + ", número " + butaca.getColumna() + " no está vendida");
            }
        }
        List<Long> yaIngresadas = butacas.stream()
                .filter(b -> b.getIngresoEn() != null)
                .map(Butaca::getId)
                .collect(Collectors.toList());
        if (!yaIngresadas.isEmpty()) {
            throw new ConflictoReservaException("Alguna de las butacas ya ingresó.", yaIngresadas);
        }
        LocalDateTime ahora = LocalDateTime.now();
        butacas.forEach(b -> b.setIngresoEn(ahora));
        butacaRepository.saveAll(butacas);
    }

    /** Deshace un ingreso marcado por error. */
    @Transactional
    public void deshacerIngreso(List<Long> seatIds) {
        List<Butaca> butacas = obtenerBloqueadas(seatIds);
        for (Butaca butaca : butacas) {
            if (butaca.getEstado() != EstadoButaca.VENDIDA || butaca.getIngresoEn() == null) {
                throw new IllegalArgumentException("La butaca fila " + butaca.getFila()
                        + ", número " + butaca.getColumna() + " no figura como ingresada");
            }
        }
        butacas.forEach(b -> b.setIngresoEn(null));
        butacaRepository.saveAll(butacas);
    }

    /**
     * REQUIRES_NEW: esto se llama desde transacciones read-only (ej. al
     * listar butacas), y Postgres rechaza un UPDATE dentro de una
     * transacción read-only. Al abrir su propia transacción de escritura,
     * funciona sin importar el modo de la transacción que la invoque.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expirarReservasVencidas() {
        int liberadas = butacaRepository.expirarReservasVencidas(LocalDateTime.now());
        if (liberadas > 0) {
            log.info("Se liberaron {} butacas con reserva vencida", liberadas);
        }
    }

    private List<Butaca> obtenerBloqueadas(List<Long> seatIds) {
        List<Long> ids = seatIds.stream().distinct().collect(Collectors.toList());
        List<Butaca> butacas = butacaRepository.findAllByIdForUpdate(ids);
        if (butacas.size() != ids.size()) {
            throw new RecursoNoEncontradoException("Alguna de las butacas no existe");
        }
        return butacas;
    }

    private void limpiar(Butaca butaca) {
        butaca.setEstado(EstadoButaca.DISPONIBLE);
        butaca.setClienteNombre(null);
        butaca.setClienteDni(null);
        butaca.setClienteEmail(null);
        butaca.setReservaHasta(null);
        butaca.setIngresoEn(null);
    }

    private boolean esDisponibleAhora(Butaca butaca, LocalDateTime ahora) {
        if (butaca.getEstado() == EstadoButaca.DISPONIBLE) {
            return true;
        }
        return butaca.getEstado() == EstadoButaca.RESERVADA
                && butaca.getReservaHasta() != null
                && butaca.getReservaHasta().isBefore(ahora);
    }

    private ReservaSeatDTO toSeatDTO(Butaca butaca) {
        return ReservaSeatDTO.builder()
                .id(butaca.getId())
                .fila(butaca.getFila())
                .columna(butaca.getColumna())
                .zonaNombre(butaca.getZona().getNombre())
                .precio(butaca.getZona().getPrecio())
                .estado(butaca.getEstado())
                .build();
    }

    private ReservaAdminDTO toAdminDTO(Butaca b) {
        return ReservaAdminDTO.builder()
                .id(b.getId())
                .zonaNombre(b.getZona().getNombre())
                .fila(b.getFila())
                .columna(b.getColumna())
                .precio(b.getZona().getPrecio())
                .estado(b.getEstado())
                .clienteNombre(b.getClienteNombre())
                .clienteDni(b.getClienteDni())
                .clienteEmail(b.getClienteEmail())
                .reservaHasta(b.getReservaHasta())
                .ingresoEn(b.getIngresoEn())
                .segundosRestantes(b.getEstado() == EstadoButaca.RESERVADA && b.getReservaHasta() != null
                        ? Math.max(0, Duration.between(LocalDateTime.now(), b.getReservaHasta()).getSeconds())
                        : null)
                .build();
    }
}
