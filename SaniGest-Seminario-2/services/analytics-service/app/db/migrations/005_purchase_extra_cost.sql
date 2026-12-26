-- Lo que cuesta una compra además de su importe sin ITBIS: selectivo, otras tasas, propina legal e ITBIS llevado al costo.
-- En una línea es su parte, según su importe: sin redondear, para que sumen lo de la compra. Lo anterior no lo registraba.
ALTER TABLE purchases ADD COLUMN extra_cost NUMERIC(18, 2) NOT NULL DEFAULT 0;
ALTER TABLE purchase_lines ADD COLUMN extra_cost NUMERIC NOT NULL DEFAULT 0;
-- Con signo, como los demás importes de la nota.
ALTER TABLE purchase_notes ADD COLUMN extra_cost NUMERIC(18, 2) NOT NULL DEFAULT 0;
