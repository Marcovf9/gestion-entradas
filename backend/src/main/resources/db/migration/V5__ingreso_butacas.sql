-- Control de acceso el día del evento: cada butaca vendida se marca como
-- "ingresó" de forma individual (una compra puede tener varias butacas y no
-- necesariamente llegan todas juntas). NULL = todavía no ingresó.
ALTER TABLE butacas ADD COLUMN ingreso_en TIMESTAMP;
