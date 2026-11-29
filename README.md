# FriendBounty 1.1.0

Actualización con interfaz gráfica para Paper 26.3.

## Uso
- `/bounty` abre el menú.
- Crear recompensa: elige un jugador conectado, confirma y el plugin retira el stack de tu mano principal.
- Retirar recompensa: abre tus recompensas y confirma la retirada.
- Ver recompensas: muestra los objetivos activos.
- Reclamar objetos: recoge entregas pendientes.
- `/bounty reload` queda reservado para administradores.

## Reglas
- Un creador puede publicar una recompensa activa.
- Un objetivo solo puede tener una recompensa activa.
- Duración máxima de 48 horas.
- El stack de la mano principal queda reservado como recompensa.
- Las muertes atribuidas a un jugador, proyectiles de jugador y TNT de jugador pueden cobrar la recompensa.
- Los objetos pendientes se pueden reclamar desde el menú.

## Actualización
Antes de reemplazar el JAR, detén el servidor y haz una copia de:
`plugins/FriendBounty/data.yml`

No borres esa carpeta: contiene las recompensas activas y entregas pendientes.

## Compilación
Sube todo el contenido del proyecto al repositorio GitHub y descarga el artifact de GitHub Actions.
La compilación contra Paper 26.3 debe verificarse en Actions antes de instalarlo.
