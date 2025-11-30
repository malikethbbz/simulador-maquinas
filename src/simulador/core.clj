(ns simulador.core
  (:gen-class)
  (:require
   [clojure.string :as str]
   [clojure.java.io :as io]))

;; ATOM PARA ERRORES GLOBALES (PARSEO, ORFANOS, ETC)

(defonce ^:dynamic *errores-global* (atom []))
(defn add-error! [s]
  (swap! *errores-global* conj s))

;; UTILIDADES BASICAS

(defn leer-lineas
  ;; Lee un archivo y devuelve un vector con las lineas no vacias.
  [ruta]
  (when (and ruta (.exists (io/file ruta)))
    (->> (slurp ruta)
         str/split-lines
         (map str/trim)
         (remove str/blank?)
         vec)))

(defn normalize-spaces
  ;; Normaliza multiples espacios consecutivos en uno.
  [s]
  (-> (or s "") str/trim (str/replace #"\s+" " ")))

(defn re-kv-pairs
  ;; Extrae pares key=value usando regex.
  ;; Devuelve un mapa con claves y valores como strings.
  [linea]
  (let [m (re-seq #"([A-Za-z0-9_-]+)=([^\s]+)" (or linea ""))]
    (into {} (map (fn [[_ k v]] [k v]) m))))

(defn parse-int-safe
  ;; Intenta parsear un entero, devuelve nil si falla.
  [s]
  (try
    (when (and s (re-matches #"-?\d+" (str s)))
      (Integer/parseInt (str s)))
    (catch Exception _
      nil)))

;; PARSERS DE MAPAS CONFIGURACION (ROBUSTOS)

(defn split-kv-map
  ;; Convierte "A:5,B:3" en {:A 5 :B 3}. Omite pares invalidos y registra errores globales.
  [s machine-id field-name]
  (if (str/blank? s)
    {}
    (->> (str/split s #",")
         (keep (fn [pair]
                 (let [[k v] (str/split pair #":" 2)]
                   (if (and k v (re-matches #"[A-Za-z]+" k))
                     (let [pv (parse-int-safe v)]
                       (if pv
                         [(keyword k) pv]
                         (do (add-error! (str "Maquina " machine-id " campo " field-name " par invalido: \"" pair "\""))
                             nil)))
                     (do (add-error! (str "Maquina " machine-id " campo " field-name " par malformado: \"" pair "\""))
                         nil)))))
         (into {}))))

(defn split-kv-map-num
  ;; Convierte "50:5,20:3" en {50 5 20 3}. Omite pares invalidos y registra errores globales.
  [s machine-id field-name]
  (if (str/blank? s)
    {}
    (->> (str/split s #",")
         (keep (fn [pair]
                 (let [[k v] (str/split pair #":" 2)]
                   (if (and k v (re-matches #"\d+" k))
                     (let [pv (parse-int-safe v)
                           pk (parse-int-safe k)]
                       (if (and pv pk)
                         [pk pv]
                         (do (add-error! (str "Maquina " machine-id " campo " field-name " par invalido: \"" pair "\""))
                             nil)))
                     (do (add-error! (str "Maquina " machine-id " campo " field-name " par malformado: \"" pair "\""))
                         nil)))))
         (into {}))))

;; MAQUINAS

(defn crear-maquina-default
  ;; Crea una maquina con valores por defecto.
  [id]
  {:id id
   :inventario {:A 10 :B 10 :C 10}
   :precios   {:A 10 :B 15 :C 20}
   :efectivo  {50 5 20 5 10 5 5 10 1 20}
   :reorden   {:A 2 :B 2 :C 2}
   :denom-umbral {50 1 20 1 10 1 5 2 1 5}
   :capacidad-por-denom {50 100 20 100 10 100 5 200 1 500}
   :ganancias 0
   :log []
   :errores []})

(defn parsear-maquina
  ;; Parseo tolerante; en caso de pares invalidos registra en errores-global y omite el par.
  [linea]
  (let [ln (normalize-spaces linea)
        id (first (str/split ln #"\s+"))
        kvs (re-kv-pairs ln)]
    (merge
     (crear-maquina-default id)
     {:id id
      :inventario (split-kv-map (get kvs "inv" "") id "inv")
      :precios (split-kv-map (get kvs "precios" "") id "precios")
      :efectivo (split-kv-map-num (get kvs "ef" "") id "ef")
      :reorden (split-kv-map (get kvs "reorden" "") id "reorden")
      :denom-umbral (split-kv-map-num (get kvs "denomumbral" "") id "denomumbral")
      :capacidad-por-denom (split-kv-map-num (get kvs "capdenom" "") id "capdenom")})))

(defn cargar-maquinas
  ;; Carga maquinas desde archivo. Si no existe, genera 20 por defecto.
  [ruta]
  (if-let [lines (leer-lineas ruta)]
    (into {} (map (fn [ln]
                    (let [m (parsear-maquina ln)]
                      [(:id m) m]))
                  lines))
    (into {} (for [n (range 1 21)]
               [(str "m" n) (crear-maquina-default (str "m" n))]))))

;; PARSE TRANSACCIONES (ROBUSTO)

(defn parsear-pago
  ;; Extrae numeros dentro de corchetes: retorna nil si no hay billetes validos.
  [s]
  (when-let [inside (second (re-find #"\[(.*)\]" (or s "")))]
    (let [vals (->> (str/split inside #"\s+")
                    (keep #(when (re-matches #"\d+" %) (parse-int-safe %)))
                    vec)]
      (when (seq vals) vals))))

(defn parsear-linea-tx
  ;; Interpreta linea y devuelve un mapa. En casos invalidos devuelve :tipo :error con msg.
  [linea]
  (let [ln (normalize-spaces linea)
        parts (str/split ln #"\s+")
        mid (first parts)
        tipo (second parts)]
    (cond
      (nil? tipo) {:tipo :error :maquina (or mid "NO_MACHINE") :linea linea :msg "[ERROR] linea malformada falta tipo"}
      (= tipo "venta")
      (let [prod (nth parts 2 nil)
            resto (str/join " " (drop 3 parts))
            pago (parsear-pago resto)
            monto-str (when (and (nil? pago) (re-find #"-?\d+" resto))
                        (first (re-seq #"-?\d+" resto)))
            monto (when monto-str (parse-int-safe monto-str))]
        (cond
          (nil? prod) {:tipo :error :maquina mid :linea linea :msg "[ERROR] venta sin producto"}
          (and (nil? pago) (nil? monto)) {:tipo :error :maquina mid :linea linea :msg "[ERROR] venta sin monto ni pago valido"}
          (and monto (neg? monto)) {:tipo :error :maquina mid :linea linea :msg (str "[ERROR] monto invalido " monto-str)}
          :else (if pago
                  {:tipo :venta :maquina mid :producto prod :pago pago}
                  {:tipo :venta :maquina mid :producto prod :monto monto})))

      (= tipo "reponer")
      (let [prod (nth parts 2 nil)
            qty-str (nth parts 3 nil)
            qty (parse-int-safe qty-str)]
        (cond
          (nil? prod) {:tipo :error :maquina mid :linea linea :msg "[ERROR] reponer sin producto"}
          (nil? qty) {:tipo :error :maquina mid :linea linea :msg (str "[ERROR] cantidad invalida " qty-str)}
          :else {:tipo :reponer :maquina mid :producto prod :cantidad qty}))

      (= tipo "retirar")
      (let [m-str (nth parts 2 nil)
            m (parse-int-safe m-str)]
        (if (nil? m)
          {:tipo :error :maquina mid :linea linea :msg (str "[ERROR] monto retirar invalido " m-str)}
          {:tipo :retirar :maquina mid :monto m}))

      :else {:tipo :error :maquina mid :linea linea :msg "[ERROR] transaccion invalida"})))

(defn cargar-transacciones
  ;; Carga y parsea todas las transacciones del archivo.
  [ruta]
  (vec (map parsear-linea-tx (leer-lineas ruta))))

;; EFECTIVO (VALIDACIONES Y OPERACIONES)

(defn agregar-pago
  ;; Suma los billetes del pago.
  [ef pago]
  (if (every? #(contains? ef %) pago)
    (reduce (fn [acc d] (update acc d (fnil inc 0))) ef pago)
    nil))

(defn restar-efectivo
  ;; Resta cantidades definidas en el mapa "cambios".
  [ef cambios]
  (reduce (fn [acc [d q]] (update acc d (fnil #(- % q) 0))) ef cambios))

(defn calcular-cambio
  ;; Algoritmo greedy para cambio exacto.
  [valor ef]
  (let [ds (sort > (keys ef))]
    (loop [restante valor
           denoms ds
           res {}]
      (cond
        (zero? restante) res
        (empty? denoms) nil
        :else
        (let [d (first denoms)
              disp (get ef d 0)
              usar (min (quot restante d) disp)]
          (if (pos? usar)
            (recur (- restante (* usar d)) (rest denoms) (assoc res d usar))
            (recur restante (rest denoms) res)))))))

;; PROCESO DE TRANSACCIONES (REGISTRA ERRORES EN :errores)

(defn procesar-venta
  [st {:keys [producto pago monto]}]
  (let [pk (keyword producto)
        precio (get-in st [:precios pk])
        inv (get-in st [:inventario pk] 0)]
    (cond
      (nil? precio) [(update st :errores conj "[ERROR] producto invalido") "[ERROR] producto invalido"]
      (<= inv 0)    [(update st :errores conj "[ERROR] inventario insuficiente") "[ERROR] inventario insuficiente"]
      :else
      (let [pago-total (or (and pago (reduce + pago)) monto 0)]
        (if (< pago-total precio)
          [(update st :errores conj "[ERROR] pago insuficiente") "[ERROR] pago insuficiente"]
          (let [ef (:efectivo st)
                ef-con-pago (if pago (agregar-pago ef pago) ef)]
            (if (and pago (nil? ef-con-pago))
              [(update st :errores conj "[ERROR] denominacion invalida") "[ERROR] denominacion invalida"]
              (let [cambio-val (- pago-total precio)
                    cambio (if (pos? cambio-val)
                             (calcular-cambio cambio-val ef-con-pago)
                             {})]
                (if (and (pos? cambio-val) (nil? cambio))
                  [(update st :errores conj "[ERROR] no hay cambio") "[ERROR] no hay cambio"]
                  (let [ef-final (if (seq cambio)
                                   (restar-efectivo ef-con-pago cambio)
                                   ef-con-pago)
                        st2 (-> st
                                (assoc-in [:inventario pk] (dec inv))
                                (assoc :efectivo ef-final)
                                (update :ganancias + precio)
                                (update :log conj (str "[VENTA] " producto)))]
                    [st2 "venta ok"]))))))))))

(defn procesar-reponer
  [st {:keys [producto cantidad]}]
  (let [pk (keyword producto)]
    (if (nil? producto)
      [(update st :errores conj "[ERROR] reponer sin producto") "[ERROR] reponer sin producto"]
      [(-> st
           (update-in [:inventario pk] (fnil + 0) cantidad)
           (update :log conj (str "[REPONER] " producto " +" cantidad)))
       "reponer ok"])))

(defn procesar-retirar
  [st {:keys [monto]}]
  (if-let [ret (calcular-cambio monto (:efectivo st))]
    [(-> st
         (update :efectivo #(restar-efectivo % ret))
         (update :log conj (str "[RETIRAR] " monto)))
     "retirar ok"]
    [(update st :errores conj "[ERROR] no es posible retirar") "[ERROR] no es posible retirar"]))

(defn procesar-transaccion
  ;; Despacha segun tipo y guarda mensaje en :errores si es error.
  [estado tx]
  (let [[nuevo msg]
        (case (:tipo tx)
          :venta (procesar-venta estado tx)
          :reponer (procesar-reponer estado tx)
          :retirar (procesar-retirar estado tx)
          (let [m (or (:msg tx) "[ERROR] transaccion invalida")]
            [(update estado :errores conj m) m]))]
    [nuevo msg]))

;; PARALELISMO (AGENTES) Y PROCESAMIENTO SEGURO

(defn ejecutar-maquina
  ;; Procesa en serie todas las transacciones de una maquina.
  [st txs]
  (reduce (fn [acc tx]
            (first (procesar-transaccion acc tx)))
          st txs))

(defn construir-agentes
  ;; Convertir el mapa de maquinas en agentes.
  [maquinas]
  (into {} (map (fn [[id m]] [id (agent m)]) maquinas)))

(defn procesar-paralelo
  ;; Envia transacciones a agentes; las transacciones cuyo id de maquina no exista
  ;; se registran en errores globales.
  [agentes txs]
  (let [grupo (group-by :maquina txs)
        agentes-keys (set (keys agentes))]
    ;; enviar a agentes existentes
    (doseq [[id ag] agentes]
      (when-let [mis (seq (get grupo id))]
        (send-off ag #(ejecutar-maquina % mis))))
    ;; registrar txs para maquinas inexistentes
    (doseq [[mid trs] grupo]
      (when (and mid (not (contains? agentes-keys mid)))
        (doseq [tx trs]
          (let [msg (or (:msg tx) "[ERROR] maquina inexistente o transaccion mal formada")]
            (add-error! (str "Maquina " mid " linea: " (:linea tx) " -> " msg))))))

    ;; esperar y recolectar estados
    (doseq [[_ ag] agentes] (await ag))
    (into {} (map (fn [[id ag]] [id @ag]) agentes))))

;; ESTADISTICAS

(defn top-10
  [estados]
  (let [s (seq estados)
        n (max 1 (int (Math/ceil (* 0.1 (count s)))))]
    (->> s
         (sort-by (fn [[_ st]] (:ganancias st)) >)
         (take n)
         (map (fn [[id st]] {:id id :ganancia (:ganancias st)}))
         vec)))

(defn maquinas-reorden-producto
  [estados]
  (->> estados
       (filter (fn [[_ st]]
                 (some (fn [[p v]]
                         (<= v (get-in st [:reorden p] 0)))
                       (:inventario st))))
       (map first)
       vec))

(defn maquinas-reorden-denominacion
  [estados]
  (->> estados
       (filter (fn [[_ st]]
                 (some (fn [[d q]]
                         (< q (get-in st [:denom-umbral d] 0)))
                       (:efectivo st))))
       (map first)
       vec))

(defn maquinas-exceso-por-denom
  [estados]
  (->> estados
       (filter (fn [[_ st]]
                 (some (fn [[d q]]
                         (> q (get-in st [:capacidad-por-denom d] Integer/MAX_VALUE)))
                       (:efectivo st))))
       (map first)
       vec))

(defn generar-estadisticas
  [estados]
  {:ganancia-total (reduce + (map (fn [[_ st]] (:ganancias st)) estados))
   :top-10 (top-10 estados)
   :reorden-productos (maquinas-reorden-producto estados)
   :reorden-denominaciones (maquinas-reorden-denominacion estados)
   :exceso-denominaciones (maquinas-exceso-por-denom estados)})

;; REPORTE

(defn formatear-estado [st]
  (str "  Inventario: " (:inventario st) "\n"
       "  Precios:    " (:precios st) "\n"
       "  Efectivo:   " (:efectivo st) "\n"
       "  Ganancias:  " (:ganancias st) "\n"
       "  Logs:\n"
       (apply str (map #(str "    " % "\n") (:log st)))
       "  Errores locales:\n"
       (apply str (map #(str "    " % "\n") (:errores st)))))

(defn generar-reporte
  [estados stats tiempo]
  (str
   "==============================\n"
   "   REPORTE DE SIMULACION\n"
   "==============================\n\n"
   "Tiempo de ejecucion (ms): " tiempo "\n\n"
   "==== Estadisticas ====\n"
   "Ganancia total: " (:ganancia-total stats) "\n"
   "Top 10%: " (:top-10 stats) "\n"
   "Reorden productos: " (:reorden-productos stats) "\n"
   "Reorden denominaciones: " (:reorden-denominaciones stats) "\n"
   "Exceso denom: " (:exceso-denominaciones stats) "\n\n"
   "==== Estado final de maquinas ====\n\n"
   (apply str
          (for [[id st] (sort-by first estados)]
            (str "Maquina " id "\n" (formatear-estado st) "\n")))))

;; REPORTE DE ERRORES (COMBINADO: LOCALES + GLOBALES)

(defn generar-reporte-errores
  [estados]
  (let [locales (apply str
                       (for [[id st] (sort-by first estados)
                             :when (seq (:errores st))]
                         (str "Maquina " id ":\n"
                              (apply str (map #(str "  " % "\n") (:errores st)))
                              "\n")))
        globales (when (seq @*errores-global*)
                   (str "Errores globales:\n"
                        (apply str (map #(str "  " % "\n") @*errores-global*))
                        "\n"))]
    (str (or (and (seq locales) locales) "")
         (or globales "Sin errores globales.\n")
         (if (and (not (seq locales)) (empty? @*errores-global*))
           "Sin errores locales.\n"
           ""))))

;; UTIL: construir ruta error

(defn ruta-error
  ;; Agrega _error antes de la extension del archivo de salida.
  [ruta]
  (let [f (io/file ruta)
        name (.getName f)
        parent (.getParent f)
        idx (.lastIndexOf name ".")
        base (if (neg? idx) name (.substring name 0 idx))
        ext  (if (neg? idx) "" (.substring name idx))
        nuevo (str base "_error" ext)]
    (str (if parent (str parent "/") "") nuevo)))

;; EJECUCION PRINCIPAL

(defn run-simulacion
  [ruta-cfg ruta-txs ruta-out]
  (reset! *errores-global* []) ;; limpiar previos
  (let [maquinas (cargar-maquinas ruta-cfg)
        txs (cargar-transacciones ruta-txs)
        agentes (construir-agentes maquinas)
        t0 (System/nanoTime)
        estados (procesar-paralelo agentes txs)
        t1 (System/nanoTime)
        ms (/ (- t1 t0) 1e6)
        stats (generar-estadisticas estados)
        reporte (generar-reporte estados stats ms)
        ruta-err (ruta-error ruta-out)
        reporte-err (generar-reporte-errores estados)]

    (spit ruta-out reporte)
    (spit ruta-err reporte-err)

    (println "Simulacion completa en" ms "ms")
    (println "Reporte guardado en:" ruta-out)
    (println "Reporte de errores guardado en:" ruta-err)
    true))

(defn -main [& _]
  (println "Archivo de configuracion (ENTER = data/maquinas.txt):")
  (let [cfg (let [l (str/trim (read-line))] (if (str/blank? l) "data/maquinas.txt" l))]
    (println "Archivo de transacciones (ENTER = data/transacciones.txt):")
    (let [txf (let [l (str/trim (read-line))] (if (str/blank? l) "data/transacciones.txt" l))]
      (println "Archivo de salida (ENTER = output/reporte.txt):")
      (let [out (let [l (str/trim (read-line))] (if (str/blank? l) "output/reporte.txt" l))]
        (run-simulacion cfg txf out)))))
