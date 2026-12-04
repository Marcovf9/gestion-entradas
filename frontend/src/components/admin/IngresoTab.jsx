import React, { useMemo, useState } from "react";
import { FaCheck, FaUndo } from "react-icons/fa";
import api from "../../services/api.js";
import ConfirmDialog from "../ui/ConfirmDialog.jsx";
import { mensajeDeError } from "../../utils/format.js";
import { agruparPorComprador, etiquetaButaca } from "./agrupar.js";

const sinAcentos = (s) => (s ?? "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "");
const soloDigitos = (s) => (s ?? "").replace(/\D/g, "");

const hora = (iso) => (iso ? new Date(iso).toLocaleTimeString("es-AR", { hour: "2-digit", minute: "2-digit" }) : "");

/**
 * Control de acceso en la puerta. Una compra puede tener varias butacas y
 * no siempre llegan todas juntas, así que el ingreso se marca butaca por
 * butaca: quien atiende busca el DNI, toca las butacas de las personas que
 * están llegando y confirma. Las que faltan quedan pendientes.
 */
export default function IngresoTab({ ventas, onCambio }) {
  const [busqueda, setBusqueda] = useState("");
  const [soloPendientes, setSoloPendientes] = useState(false);
  const [seleccion, setSeleccion] = useState(() => new Set());
  const [deshacer, setDeshacer] = useState(null);
  const [procesando, setProcesando] = useState(false);
  const [error, setError] = useState("");

  const grupos = useMemo(() => agruparPorComprador(ventas), [ventas]);
  const totalIngresadas = useMemo(() => ventas.filter((v) => v.ingresoEn).length, [ventas]);

  const filtrados = useMemo(() => {
    const q = sinAcentos(busqueda.trim());
    const qDni = soloDigitos(busqueda);
    return grupos.filter((g) => {
      if (soloPendientes && g.butacas.every((b) => b.ingresoEn)) return false;
      if (!q) return true;
      return (
        sinAcentos(g.nombre).includes(q) ||
        sinAcentos(g.email).includes(q) ||
        (qDni.length > 0 && soloDigitos(g.dni).includes(qDni))
      );
    });
  }, [grupos, busqueda, soloPendientes]);

  // Solo cuentan las butacas elegidas que siguen pendientes: si otro control
  // ya marcó una (se ve en el siguiente refresco), se descarta sola.
  const pendientesPorId = useMemo(() => new Set(ventas.filter((v) => !v.ingresoEn).map((v) => v.id)), [ventas]);
  const elegidas = (g) => g.butacas.filter((b) => seleccion.has(b.id) && pendientesPorId.has(b.id));

  const alternar = (id) =>
    setSeleccion((prev) => {
      const sig = new Set(prev);
      if (sig.has(id)) sig.delete(id);
      else sig.add(id);
      return sig;
    });

  const elegirPendientes = (g) =>
    setSeleccion((prev) => {
      const sig = new Set(prev);
      g.butacas.filter((b) => !b.ingresoEn).forEach((b) => sig.add(b.id));
      return sig;
    });

  const enviar = async (ruta, ids) => {
    setProcesando(true);
    setError("");
    try {
      await api.post(ruta, { seatIds: ids });
      setSeleccion((prev) => {
        const sig = new Set(prev);
        ids.forEach((id) => sig.delete(id));
        return sig;
      });
    } catch (err) {
      setError(mensajeDeError(err, "No se pudo registrar el ingreso."));
    } finally {
      // Siempre se recarga: si falló por un conflicto, así se ve el estado real.
      await onCambio();
      setProcesando(false);
    }
  };

  const marcar = (g) => enviar("/reservas/ingreso", elegidas(g).map((b) => b.id));

  const confirmarDeshacer = async () => {
    await enviar("/reservas/ingreso/deshacer", [deshacer.id]);
    setDeshacer(null);
  };

  const porcentaje = ventas.length ? Math.round((totalIngresadas / ventas.length) * 100) : 0;

  return (
    <div>
      <div className="door-count" role="status">
        <div>
          <strong>{totalIngresadas}</strong> de {ventas.length} {ventas.length === 1 ? "butaca ingresó" : "butacas ingresaron"}
        </div>
        <div className="door-count__bar" aria-hidden="true">
          <span style={{ width: `${porcentaje}%` }} />
        </div>
      </div>

      <div className="admin-toolbar">
        <input
          type="search"
          className="admin-search"
          placeholder="Buscar por DNI o nombre"
          value={busqueda}
          onChange={(e) => setBusqueda(e.target.value)}
          aria-label="Buscar comprador"
          autoComplete="off"
        />
        <label className="door-filter">
          <input type="checkbox" checked={soloPendientes} onChange={(e) => setSoloPendientes(e.target.checked)} /> Solo con
          pendientes
        </label>
      </div>

      {error && (
        <p className="notice notice--error" role="alert">
          {error}
        </p>
      )}

      {filtrados.length === 0 ? (
        <p className="admin-empty">
          {ventas.length === 0 ? "Todavía no hay ventas confirmadas." : "No hay compras que coincidan con la búsqueda."}
        </p>
      ) : (
        <ul className="res-list">
          {filtrados.map((g) => {
            const ingresadas = g.butacas.filter((b) => b.ingresoEn).length;
            const pendientes = g.butacas.length - ingresadas;
            const aMarcar = elegidas(g);
            return (
              <li key={g.clave} className={`res-card door-card ${pendientes === 0 ? "door-card--listo" : ""}`}>
                <div className="res-card__head">
                  <div>
                    <h3>{g.nombre}</h3>
                    <p>DNI {g.dni}</p>
                  </div>
                  <span className={`door-badge ${pendientes === 0 ? "door-badge--ok" : ""}`}>
                    {pendientes === 0 ? (
                      <>
                        <FaCheck aria-hidden="true" /> Completo
                      </>
                    ) : (
                      `Ingresaron ${ingresadas} de ${g.butacas.length}`
                    )}
                  </span>
                </div>

                <ul className="door-seats">
                  {g.butacas.map((b) => {
                    const entro = Boolean(b.ingresoEn);
                    const elegida = seleccion.has(b.id) && !entro;
                    return (
                      <li key={b.id}>
                        <button
                          type="button"
                          className={`door-seat ${entro ? "door-seat--in" : ""} ${elegida ? "door-seat--sel" : ""}`}
                          aria-pressed={entro ? undefined : elegida}
                          title={entro ? `Ingresó a las ${hora(b.ingresoEn)} · tocá para deshacer` : b.zonaNombre}
                          disabled={procesando}
                          onClick={() => (entro ? setDeshacer({ butaca: b, grupo: g, id: b.id }) : alternar(b.id))}
                        >
                          <span className="door-seat__label">{etiquetaButaca(b)}</span>
                          <span className="door-seat__state">
                            {entro ? (
                              <>
                                <FaCheck aria-hidden="true" /> {hora(b.ingresoEn)}
                              </>
                            ) : elegida ? (
                              "Entra"
                            ) : (
                              "Pendiente"
                            )}
                          </span>
                        </button>
                      </li>
                    );
                  })}
                </ul>

                {pendientes > 0 && (
                  <div className="res-card__foot">
                    <button type="button" className="btn btn--ghost btn--sm" onClick={() => elegirPendientes(g)} disabled={procesando}>
                      Elegir todas las pendientes ({pendientes})
                    </button>
                    <button
                      type="button"
                      className="btn btn--whatsapp"
                      disabled={aMarcar.length === 0 || procesando}
                      onClick={() => marcar(g)}
                    >
                      <FaCheck aria-hidden="true" /> Marcar ingreso{aMarcar.length > 0 ? ` (${aMarcar.length})` : ""}
                    </button>
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}

      {deshacer && (
        <ConfirmDialog
          title="Deshacer ingreso"
          confirmLabel="Sí, deshacer"
          danger
          busy={procesando}
          onConfirm={confirmarDeshacer}
          onCancel={() => setDeshacer(null)}
        >
          <p>
            <FaUndo aria-hidden="true" /> La butaca <strong>{etiquetaButaca(deshacer.butaca)}</strong> de{" "}
            <strong>{deshacer.grupo.nombre}</strong> ya figura como ingresada. ¿La volvés a dejar pendiente?
          </p>
        </ConfirmDialog>
      )}
    </div>
  );
}
