# Simulador de Maquinas Vendedoras

Simulador que modela el comportamiento de varias maquinas vendedoras funcionando al mismo tiempo.  
El programa fue escrito en Clojure y permite cargar una configuracion inicial de maquinas, procesar un conjunto de transacciones y generar un reporte final con estadisticas y el estado actualizado de cada maquina.

---

# 1. Como correr el programa

## Requisitos
- Tener instalado Clojure CLI  
- Mantener la siguiente estructura de carpetas dentro del proyecto:

```
project/
 ├── src/
 │    └── simulador/
 │         └── core.clj
 ├── data/
 │    ├── maquinas.txt
 │    ├── transacciones.txt
 │    └── otros archivos opcionales
 ├── output/
 │    └── reporte.txt
```

## Ejecucion

En la raiz del proyecto, se ejecuta:

```
clj -M -m simulador.core
```

El programa me pedira las rutas de:

1. Archivo de maquinas  
2. Archivo de transacciones  
3. Archivo donde quiero guardar el reporte  

Si se deja vacio y solo se presiona ENTER, se usaran los valores por defecto.

Ejemplo:

```
Archivo de configuracion (ENTER = data/maquinas.txt):
data/maquinas.txt

Archivo de transacciones (ENTER = data/transacciones.txt):
data/transacciones.txt

Archivo de salida (ENTER = output/reporte.txt):
output/reporte.txt
```

Al final aparecera algo como:

```
Simulacion completa en 3.0 ms
Reporte guardado en: output/reporte.txt
```

---

# 2. Explicacion tecnica del funcionamiento

Documentacion clara sobre que hace cadaparte del codigo.

---

## 2.1 Lectura y limpieza de archivos

Funciones como `leer-lineas`, `normalize-spaces` y `re-kv-pairs` se encargan de:

- Leer archivos de texto linea por linea  
- Quitar espacios extra  
- Interpretar configuraciones tipo `clave=valor`  

Esto hace que el formato de entrada sea mas flexible y evite errores por espacios extras o lineas vacias.

---

## 2.2 Conversion de cadenas a mapas

Las funciones `split-kv-map` y `split-kv-map-num` convierten texto como:

```
A:10,B:5
50:3,20:10
```

en mapas:

```
{:A 10 :B 5}
{50 3 20 10}
```

Estas se usan directamente para inventarios, precios y efectivo.

---

## 2.3 Creacion de maquinas

`crear-maquina-default`, `parsear-maquina` y `cargar-maquinas` arman las maquinas con valores default y luego reemplazan lo que venga en el archivo.

El resultado final es un mapa donde cada clave es el ID de una maquina y el valor es todo su estado interno.

---

## 2.4 Lectura de transacciones

`parsear-linea-tx` y `parsear-pago` convierten instrucciones como:

```
m1 venta A [10 10]
m2 reponer C 5
m3 retirar 50
```

a estructuras uniformes como:

```
{:tipo :venta :maquina "m1" :producto "A" :pago [10 10]}
{:tipo :reponer :maquina "m2" :producto "C" :cantidad 5}
{:tipo :retirar :maquina "m3" :monto 50}
```

Principalmente simplifica el procesamiento posterior.

---

## 2.5 Manejo de efectivo

Las funciones `agregar-pago`, `restar-efectivo` y `calcular-cambio` resuelven lo siguiente:

- Agregar dinero al aceptar un pago  
- Quitar dinero al dar cambio o retirar efectivo  
- Determinar si existe cambio exacto usando un algoritmo greedy  

Esto imita el comportamiento de una maquina vendedora que si es real.

---

## 2.6 Logica de las operaciones

Las funciones principales:

- `procesar-venta`
- `procesar-reponer`
- `procesar-retirar`

Se encargan de actualizar el estado de la maquina segun cada tipo de transaccion.  
En el caso de ventas, se valida inventario, pago, cambio y se actualizan ganancias y el inventario.

---

## 2.7 Paralelismo con agentes

El simulador convierte cada maquina en un agent mediante `construir-agentes`.  
Cada agent procesa sus transacciones de manera independiente usando `send-off`, lo que permite que todas las maquinas avancen en paralelo.

Este modelo es adecuado porque cada maquina funciona como una entidad separada, igual que en la vida real.

---

## 2.8 Estadisticas y reporte

Finalmente, se reportan los datos que buscamos, como:

- Top 10% de maquinas con mayores ganancias  
- Maquinas que necesitan reorden de productos  
- Maquinas que requieren recargar denominaciones  
- Maquinas que superan su capacidad de efectivo  

La funcion `generar-reporte` construye un documento con todo lo anterior.

---

# 3. Reflexion personal del desarrollo

Fue un desafio totalmente, ya que Clojure como lengua se me hace tanto familiar como desconocido; tratar de hacer el simulador me ayudo a entender un poco mejor el uso de mapas, el procesamiento funcional de datos, manejo de archivos y el paralelismo efectivo con agentes en Clojure.  
Igual fue util para organizar la logica paso a paso y validar cada detalle del comportamiento de las maquinas vendedoras.  

---

# 4. Apoyo en IA

Durante el desarrollo utilice ChatGPT como herramienta de apoyo en diferentes aspectos del proyecto.  
Le di prioridad a que el uso fuera siempre responsable y etico, principalmente limitado a "tasks" como:

- Correccion de errores dentro del codigo  
- Traduccion de partes que originalmente tenia en Python y busque adaptar a Clojure  
- Generacion de archivos de prueba (`maquinas_x.txt` y `transacciones_x.txt`) siguiendo un template propio, para poder crear casos de prueba "infinitos".
- Aclaracion de dudas sobre estructuras del lenguaje  

El diseño del programa, la organizacion de funciones, la implementacion final y las pruebas fueron realizadas por mi.  
El asistente se uso unicamente como referencia tecnica y para mejorar la claridad del codigo y de este propio README.

---