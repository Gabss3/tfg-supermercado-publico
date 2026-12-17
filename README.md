# Sistema de localización de productos en un supermercado

Trabajo de Fin de Grado — Ingeniería Informática, Universidad Autónoma de Madrid.

Sistema pensado para una pantalla táctil a la entrada de un supermercado. El cliente indica uno o varios productos y el sistema le muestra **dónde están** y **cuál es el recorrido más corto** para recogerlos todos, empezando en la entrada. Un administrador puede modificar el plano (nodos y pasillos) y el catálogo (qué producto está en qué punto) sin tocar código ni reiniciar el servidor.

> **Estado actual:** el backend (API REST, base de datos, cálculo de rutas, seguridad del panel de administración) está implementado y probado. Los frontends (cliente, administración y herramienta de calibración del mapa) están pendientes. Ver [Hoja de ruta](#hoja-de-ruta).

---

## Índice

1. [Qué hace](#qué-hace)
2. [Tecnologías](#tecnologías)
3. [Cómo funciona por dentro](#cómo-funciona-por-dentro)
4. [Estructura del proyecto](#estructura-del-proyecto)
5. [Puesta en marcha](#puesta-en-marcha)
6. [Configuración](#configuración)
7. [Datos iniciales (seed)](#datos-iniciales-seed)
8. [Referencia de la API](#referencia-de-la-api)
9. [Gestión de errores](#gestión-de-errores)
10. [Seguridad](#seguridad)
11. [Tests](#tests)
12. [Decisiones de diseño](#decisiones-de-diseño)
13. [Limitaciones conocidas](#limitaciones-conocidas)
14. [Hoja de ruta](#hoja-de-ruta)

---

## Qué hace

**Cliente (sin login)**
- Busca productos por nombre (autocompletado, sin distinguir mayúsculas).
- Pide la ruta para uno o varios productos y recibe:
  - las **paradas** ordenadas en el orden de visita recomendado;
  - el **camino completo** (lista de puntos, incluidos los cruces intermedios) para dibujarlo sobre el plano sin atravesar estanterías.

**Administrador (login HTTP Basic)**
- Crea y elimina nodos del grafo (cruces, puntos de producto y la entrada).
- Crea y elimina aristas (tramos de pasillo entre dos nodos).
- Crea, modifica y elimina productos y los asigna a un nodo.
- Cada cambio en el grafo se aplica al instante: el grafo en memoria se reconstruye desde la base de datos.

---

## Tecnologías

| Capa | Tecnología |
|---|---|
| Lenguaje | Java 17 (compila y ejecuta también en versiones superiores) |
| Framework | Spring Boot 4.1.1 (Spring Framework 7) |
| Persistencia | Spring Data JPA + Hibernate 7 |
| Base de datos | PostgreSQL |
| Grafos y rutas | JGraphT 1.5.3 (Dijkstra) |
| Validación | Jakarta Bean Validation (`spring-boot-starter-validation`) |
| Seguridad | Spring Security (HTTP Basic, usuario administrador único) |
| JSON | Jackson 3 (`tools.jackson.*`) |
| Build | Maven (wrapper incluido: `./mvnw`) |
| Tests | JUnit 6, Spring Boot Test, Spring Security Test |

---

## Cómo funciona por dentro

### El plano como grafo

El supermercado se modela como un **grafo no dirigido**:

- **Nodos** (`NodoGrafo`): puntos del plano con coordenadas normalizadas `x`, `y` entre 0 y 1. El frontend multiplica por el tamaño de la imagen del plano para dibujar. Tres tipos:
  - `ENTRADA`: punto de inicio de toda ruta. **Debe existir exactamente uno.**
  - `CRUCE`: intersección de pasillos o punto de paso.
  - `PRODUCTO`: punto frente a una estantería donde hay productos.
- **Aristas** (`AristaGrafo`): tramos transitables entre dos nodos. Al ser el grafo no dirigido, "origen" y "destino" son solo una convención de almacenamiento; una arista A–B es la misma que B–A.
- **Productos** (`Producto`): cada producto pertenece a un nodo. Un nodo puede tener muchos productos.

```
Entidades
  NodoGrafo 1 ──── * Producto
  NodoGrafo 1 ──── * AristaGrafo (como origen)
  NodoGrafo 1 ──── * AristaGrafo (como destino)
```

Al borrar un nodo se borran sus productos y sus aristas (`@OnDelete(CASCADE)` a nivel de base de datos).

### Pesos de las aristas

El peso de una arista **no se guarda**: se calcula al cargar el grafo como la distancia euclídea entre sus dos nodos. Así, si el administrador mueve o crea un nodo, los pesos siempre son coherentes con las coordenadas.

### Cálculo de la ruta

1. El cliente envía los ids de los productos que quiere.
2. Se obtiene el nodo de cada producto (los productos que comparten nodo cuestan distancia 0 entre sí).
3. Se parte de la `ENTRADA` y se aplica la heurística del **vecino más cercano**: en cada paso se visita el producto pendiente más cercano al punto actual. Las distancias entre nodos se calculan con **Dijkstra** sobre el grafo.
4. Se concatenan los caminos de Dijkstra entre paradas consecutivas para obtener el **camino completo**, incluyendo los cruces intermedios.

La heurística no garantiza el recorrido óptimo global (es una variante del problema del viajante), pero es rápida y da resultados razonables para listas de la compra típicas.

### El grafo en memoria

`GrafoTiendaServicio` mantiene el grafo en memoria. Se construye:

- al arrancar la aplicación (después del seed de datos);
- tras cada alta o baja de nodos y aristas desde el panel de administración (`reconstruirGrafo()`).

La reconstrucción crea un grafo nuevo en local y lo intercambia de golpe por el anterior, de modo que las peticiones en curso nunca ven un grafo a medio construir.

---

## Estructura del proyecto

```
tfgSupermercado/
└── backend/
    ├── pom.xml
    ├── mvnw / mvnw.cmd
    └── src/
        ├── main/
        │   ├── java/com/tfg/supermercado/backend/
        │   │   ├── BackendApplication.java      # Punto de entrada
        │   │   ├── TipoNodo.java                # Enum: CRUCE, PRODUCTO, ENTRADA
        │   │   ├── seedLoader.java              # Carga datos iniciales desde JSON
        │   │   ├── config/
        │   │   │   └── SecurityConfig.java      # Reglas de acceso y usuario admin
        │   │   ├── controller/
        │   │   │   ├── ClienteController.java       # /api/ruta, /api/productos/buscar
        │   │   │   ├── GrafoAdminController.java    # /api/admin/nodos, /aristas
        │   │   │   └── ProductoAdminController.java # /api/admin/productos
        │   │   ├── dto/                         # Objetos de entrada/salida de la API
        │   │   ├── entidades/                   # NodoGrafo, AristaGrafo, Producto (JPA)
        │   │   ├── excepciones/                 # Excepciones propias + manejador global
        │   │   ├── repositorios/                # Interfaces Spring Data JPA
        │   │   └── servicio/
        │   │       └── GrafoTiendaServicio.java # Grafo en memoria, Dijkstra, ordenación
        │   └── resources/
        │       ├── application.properties
        │       └── data/                        # nodo.json, arista.json, producto.json
        └── test/java/com/tfg/supermercado/backend/
            ├── BackendApplicationTests.java
            ├── GrafoPruebaTest.java             # Algoritmo en puro JUnit (sin BD)
            ├── GrafoDesdeBdTest.java            # Grafo construido desde la BD
            └── RepositoryTest.java              # Persistencia de entidades
```

Las entidades JPA nunca se exponen directamente por la API: siempre se traducen a DTOs.

---

## Puesta en marcha

### Requisitos

- JDK 17 o superior
- PostgreSQL en marcha en `localhost:5432` (en macOS, por ejemplo, [Postgres.app](https://postgresapp.com))
- No hace falta instalar Maven: se usa el wrapper `./mvnw`

### 1. Crear la base de datos

```bash
createdb supermercado_db
```

### 2. Revisar la conexión

Edita `backend/src/main/resources/application.properties` si tu usuario de PostgreSQL es distinto (ver [Configuración](#configuración)).

### 3. Arrancar

Desde la carpeta `backend/` (importante: el seed lee los JSON con ruta relativa):

```bash
cd backend
./mvnw spring-boot:run
```

La primera vez, Hibernate crea las tablas y el seed las rellena con un supermercado de ejemplo (9 nodos, 10 aristas, 10 productos). La API queda en `http://localhost:8080`.

### 4. Probar

```bash
# Buscar productos (público)
curl "http://localhost:8080/api/productos/buscar?q=le"

# Ruta para Leche (id 1) y Mantequilla (id 4) (público)
curl "http://localhost:8080/api/ruta?productos=1&productos=4"

# Listar nodos (requiere admin)
curl -u admin:admin http://localhost:8080/api/admin/nodos
```

### Reiniciar la base de datos desde cero

Si cambias entidades de forma incompatible (por ejemplo, el tipo de una columna), `ddl-auto=update` no puede migrarlas. En desarrollo, lo más simple es borrar las tablas y dejar que se regeneren:

```bash
psql supermercado_db -c "DROP TABLE producto, arista_grafo, nodo_grafo CASCADE;"
```

---

## Configuración

`backend/src/main/resources/application.properties`:

```properties
spring.application.name=backend
spring.datasource.url=jdbc:postgresql://localhost:5432/supermercado_db
spring.datasource.username=<tu_usuario_postgres>
spring.datasource.password=
spring.jpa.hibernate.ddl-auto=update

admin.user=${ADMIN_USER:admin}
admin.password=${ADMIN_PASSWORD:admin}
```

| Propiedad | Descripción |
|---|---|
| `spring.datasource.*` | Conexión a PostgreSQL. |
| `spring.jpa.hibernate.ddl-auto` | `update` crea y amplía tablas automáticamente. Válido para desarrollo; en producción se recomienda gestionar el esquema con migraciones (Flyway/Liquibase). |
| `admin.user` / `admin.password` | Credenciales del administrador. Se leen de las variables de entorno `ADMIN_USER` y `ADMIN_PASSWORD`; si no existen, valen `admin`/`admin`. **Define siempre las variables de entorno fuera de un entorno de desarrollo.** |

Ejemplo:

```bash
ADMIN_USER=gerente ADMIN_PASSWORD='una-clave-larga' ./mvnw spring-boot:run
```

---

## Datos iniciales (seed)

`seedLoader` se ejecuta al arrancar (antes que el servicio del grafo) y **solo si las tres tablas están vacías**. Lee `src/main/resources/data/`:

| Fichero | Contenido |
|---|---|
| `nodo.json` | `id` local, `x`, `y`, `tipo` |
| `arista.json` | `id`, `nodo_origen_id`, `nodo_destino_id` (ids locales del JSON) |
| `producto.json` | `id`, `nombre`, `nodo_id` (id local del JSON) |

Los ids del JSON son locales: el cargador los traduce a los ids reales que genera la base de datos.

Plano de ejemplo incluido:

```
 y=0.0                 [9 ENTRADA] x=0.3
                         /     \
 y=0.2        [4 CRUCE] ────── [5 CRUCE]
              x=0.2              x=0.4
 y=0.3        [3 PRODUCTO]         |
 y=0.4           |             [6 PRODUCTO]
 y=0.5        [2 PRODUCTO]     [7 PRODUCTO]
 y=0.7        [1 CRUCE] ────── [8 CRUCE]
```

Productos de ejemplo: Leche y Cereal (nodo 2), Pan, Yogur y Carne (nodo 3), Huevos, Queso y Verdura (nodo 6), Mantequilla y Fruta (nodo 7).

---

## Referencia de la API

Todas las respuestas son JSON. Los errores siguen un formato único (ver [Gestión de errores](#gestión-de-errores)).

### Endpoints públicos (cliente)

#### `GET /api/productos/buscar?q={texto}`

Busca productos cuyo nombre contenga el texto, sin distinguir mayúsculas. Si `q` tiene menos de 2 caracteres (tras quitar espacios) devuelve una lista vacía.

```json
[
  { "id": 1, "nombre": "Leche" },
  { "id": 7, "nombre": "Cereal" }
]
```

#### `GET /api/ruta?productos={id}&productos={id}...`

Calcula la ruta para una lista de productos. Los ids repetidos se ignoran.

```
GET /api/ruta?productos=1&productos=4
```

```json
{
  "paradas": [
    { "idProducto": 1, "nombreProducto": "Leche", "x": 0.2, "y": 0.5 },
    { "idProducto": 4, "nombreProducto": "Mantequilla", "x": 0.4, "y": 0.5 }
  ],
  "puntos": [
    { "x": 0.3, "y": 0.0 },
    { "x": 0.2, "y": 0.2 },
    { "x": 0.2, "y": 0.3 },
    { "x": 0.2, "y": 0.5 },
    { "x": 0.2, "y": 0.7 },
    { "x": 0.4, "y": 0.7 },
    { "x": 0.4, "y": 0.5 }
  ]
}
```

- `paradas`: productos en el orden de visita (para listar y marcar en el plano).
- `puntos`: polilínea completa desde la entrada, incluidos los cruces, para dibujar el recorrido.

| Código | Cuándo |
|---|---|
| 400 | Falta el parámetro o un id no es numérico |
| 404 | Algún producto no existe |
| 409 | El grafo no está conectado y no hay camino hasta algún producto |
| 500 | No hay nodo `ENTRADA` definido en el grafo |

### Endpoints de administración (requieren HTTP Basic)

#### Nodos

| Método | Ruta | Descripción |
|---|---|---|
| `GET` | `/api/admin/nodos` | Lista todos los nodos |
| `POST` | `/api/admin/nodos` | Crea un nodo (201) |
| `DELETE` | `/api/admin/nodos/{id}` | Elimina un nodo con sus aristas y productos |
| `GET` | `/api/admin/nodos/{id}/productos` | Productos de un nodo |

Cuerpo de `POST /api/admin/nodos`:

```json
{ "x": 0.6, "y": 0.5, "tipoNodo": "PRODUCTO" }
```

- `x`, `y`: obligatorios, entre 0.0 y 1.0.
- `tipoNodo`: `CRUCE`, `PRODUCTO` o `ENTRADA`.

Reglas (error 409 si se incumplen):
- El **primer nodo** del grafo debe ser de tipo `ENTRADA`.
- No puede haber **más de un** nodo `ENTRADA`.
- El nodo `ENTRADA` **no se puede eliminar**.

#### Aristas

| Método | Ruta | Descripción |
|---|---|---|
| `GET` | `/api/admin/aristas` | Lista todas las aristas |
| `POST` | `/api/admin/aristas` | Crea una arista (201) |
| `DELETE` | `/api/admin/aristas/{id}` | Elimina una arista |

Cuerpo de `POST /api/admin/aristas`:

```json
{ "nodoOrigenId": 8, "nodoDestinoId": 10 }
```

Reglas: ambos nodos deben existir (404), no pueden ser el mismo (400) y la arista no puede existir ya en ninguno de los dos sentidos (409).

#### Productos

| Método | Ruta | Descripción |
|---|---|---|
| `POST` | `/api/admin/productos` | Crea un producto (201) |
| `PUT` | `/api/admin/productos/{id}` | Modifica nombre y/o nodo |
| `DELETE` | `/api/admin/productos/{id}` | Elimina un producto |

Cuerpo de `POST` y `PUT`:

```json
{ "nombre": "Galletas", "nodoId": 10 }
```

`nombre` no puede estar vacío y `nodoId` debe ser un nodo existente (404 si no).

### Ejemplo completo: añadir una estantería nueva

```bash
# 1. Crear el nodo (anota el id que devuelve, p. ej. 10)
curl -u admin:admin -X POST http://localhost:8080/api/admin/nodos \
  -H "Content-Type: application/json" \
  -d '{"x": 0.6, "y": 0.5, "tipoNodo": "PRODUCTO"}'

# 2. Conectarlo al pasillo
curl -u admin:admin -X POST http://localhost:8080/api/admin/aristas \
  -H "Content-Type: application/json" \
  -d '{"nodoOrigenId": 8, "nodoDestinoId": 10}'

# 3. Colocar un producto en él
curl -u admin:admin -X POST http://localhost:8080/api/admin/productos \
  -H "Content-Type: application/json" \
  -d '{"nombre": "Galletas", "nodoId": 10}'
```

---

## Gestión de errores

Todos los errores se devuelven con el mismo formato, gracias a un `@RestControllerAdvice` global (`excepciones/ManejadorErrores`):

```json
{ "mensaje": "Producto no encontrado: 999" }
```

| Código | Origen |
|---|---|
| 400 | Validación del cuerpo (`@Valid`), JSON mal formado, tipo de parámetro incorrecto, parámetro obligatorio ausente, petición inválida (`PeticionInvalidaException`) |
| 404 | `RecursoNoEncontradoException`, o ruta inexistente |
| 405 | Método HTTP no permitido |
| 409 | `ConflictoException` (reglas de negocio: entrada duplicada, arista repetida, grafo no conexo…) |
| 500 | Cualquier error no previsto (se registra en el log y se devuelve un mensaje genérico) |

Los controladores no contienen `try/catch`: lanzan excepciones propias y el manejador las traduce al código HTTP correspondiente.

> Los 401/403 los genera Spring Security antes de llegar a los controladores, por lo que no usan este formato (ver [Limitaciones](#limitaciones-conocidas)).

---

## Seguridad

- `/api/admin/**` exige autenticación **HTTP Basic** con un único usuario administrador (rol `ADMIN`), definido en memoria a partir de `admin.user` y `admin.password`. La contraseña se cifra con BCrypt.
- Todo lo demás (`/api/ruta`, `/api/productos/buscar`) es **público**, porque el cliente de la pantalla táctil no inicia sesión.
- **CSRF está desactivado:** la API es *stateless*, se autentica con la cabecera `Authorization` en cada petición y no usa cookies de sesión, por lo que CSRF no aplica.
- HTTP Basic envía las credenciales en cada petición: **en producción debe servirse siempre por HTTPS.**

---

## Tests

```bash
./mvnw test
```

Los tests de Spring (`@SpringBootTest`) se conectan a la base de datos real, por lo que **PostgreSQL debe estar en marcha** y la base de datos creada.

| Clase | Qué comprueba |
|---|---|
| `GrafoPruebaTest` | Dijkstra y la heurística del vecino más cercano con un grafo construido a mano. No usa Spring ni BD. |
| `GrafoDesdeBdTest` | Que el grafo cargado desde la BD (datos del seed) tiene 9 nodos y 10 aristas, que existe camino entre productos reales y que la heurística ordena correctamente. |
| `RepositoryTest` | Guardado y recuperación de nodos, aristas y productos relacionados (transaccional: no deja datos). |
| `BackendApplicationTests` | Que el contexto de Spring arranca. |

---

## Decisiones de diseño

- **Grafo sobre matriz.** El plano es un conjunto de puntos conectados por pasillos; un grafo permite calcular caminos reales siguiendo los pasillos (no en línea recta) y es fácil de editar: añadir o mover una estantería es añadir o mover un nodo.
- **Coordenadas normalizadas (0–1).** El backend no depende de la resolución de la imagen del plano; el frontend escala.
- **Pesos derivados, no almacenados.** Evita incoherencias entre coordenadas y distancias.
- **Productos asociados a nodos, no a coordenadas.** Reorganizar el supermercado es cuestión de mover un producto a otro nodo o mover el nodo.
- **Grafo en memoria con reconstrucción.** El plano de un supermercado es pequeño y cambia poco; cargar todo el grafo es barato y evita consultar la BD en cada ruta.
- **DTOs en lugar de entidades.** La API no queda acoplada al modelo de persistencia.
- **Un único administrador con HTTP Basic.** Suficiente para el alcance del proyecto; ampliable a JWT/roles si hicieran falta varios usuarios.

---

## Limitaciones conocidas

- **Heurística, no óptimo.** El vecino más cercano puede dar rutas algo más largas que la óptima para listas grandes.
- **Respuestas 401/403 sin formato JSON** del proyecto (usan el cuerpo por defecto de Spring Security).
- **Credenciales por defecto** `admin`/`admin` si no se definen las variables de entorno.
- **`ddl-auto=update`** no migra cambios incompatibles de esquema; para producción haría falta Flyway/Liquibase.
- **Instancia única:** el grafo vive en la memoria de cada instancia; con varias instancias del backend habría que sincronizar la recarga.
- El seed lee los JSON con ruta relativa, así que debe lanzarse desde `backend/`.
- No hay todavía frontend.

---

## Hoja de ruta

- [x] Modelo de datos y persistencia (nodos, aristas, productos)
- [x] Carga de datos iniciales
- [x] Grafo en memoria, Dijkstra y ordenación de la ruta
- [x] API de cliente (búsqueda y ruta con camino completo)
- [x] API de administración (nodos, aristas, productos) con validación
- [x] Gestión de errores global y seguridad
- [ ] Tests de los controladores con MockMvc
- [ ] Frontend de cliente: buscador, lista de la compra y dibujo de la ruta sobre el plano
- [ ] Herramienta de calibración del mapa: colocar nodos y aristas sobre la imagen del plano
- [ ] Panel de administración de productos
- [ ] Mejora de la heurística de orden (2-opt)
- [ ] Respuestas 401/403 en JSON
- [ ] Migraciones de esquema y despliegue