package com.tfg.supermercado.backend.servicio;

import org.jgrapht.graph.DefaultWeightedEdge;
import org.jgrapht.graph.SimpleWeightedGraph;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.jgrapht.GraphPath;
import com.tfg.supermercado.backend.excepciones.ConflictoException;

import com.tfg.supermercado.backend.TipoNodo;
import com.tfg.supermercado.backend.entidades.NodoGrafo;
import com.tfg.supermercado.backend.entidades.Producto;
import com.tfg.supermercado.backend.repositorios.AristaGrafoRepository;
import com.tfg.supermercado.backend.repositorios.NodoGrafoRepository;

import java.util.ArrayList;
import java.util.List;

import org.jgrapht.Graph;
import org.jgrapht.alg.shortestpath.DijkstraShortestPath;

@Service 
@Order(2)
public class GrafoTiendaServicio implements CommandLineRunner {
    @Autowired
    private NodoGrafoRepository nodoGrafoRepository;
    @Autowired
    private AristaGrafoRepository aristaGrafoRepository;

    private Graph<NodoGrafo, DefaultWeightedEdge> grafo;
    private NodoGrafo entrada;

    private static final String SIN_ENTRADA =
        "La tienda no tiene una entrada definida, así que no se pueden calcular rutas. Avisa a un empleado.";

    @Override
    public void run(String... args) throws Exception {
        reconstruirGrafo();
    }

    public synchronized void reconstruirGrafo() {
        Graph<NodoGrafo, DefaultWeightedEdge> nuevoGrafo =
                new SimpleWeightedGraph<>(DefaultWeightedEdge.class);

        nodoGrafoRepository.findAll().forEach(nuevoGrafo::addVertex);

        aristaGrafoRepository.findAll().forEach(arista -> {
            DefaultWeightedEdge edge = nuevoGrafo.addEdge(arista.getNodoOrigen(), arista.getNodoDestino());
            nuevoGrafo.setEdgeWeight(edge, distancia(arista.getNodoOrigen(), arista.getNodoDestino()));
        });

        NodoGrafo nuevaEntrada = nodoGrafoRepository.findByTipoNodo(TipoNodo.ENTRADA);

        this.grafo = nuevoGrafo;
        this.entrada = nuevaEntrada;
    }


// ---------- helpers ----------
    /*Funcion que ordena los productos por el vecino más cercano y devuelve la ruta de productos */
    public List<Producto> ordenarRuta(List<Producto> productos) {
        DijkstraShortestPath<NodoGrafo, DefaultWeightedEdge> dijkstra = new DijkstraShortestPath<>(grafo);
        List<Producto> pendientes = new ArrayList<>(productos);
        List<Producto> ruta = new ArrayList<>();
        NodoGrafo actual = entrada;

        if (actual == null){
            throw new ConflictoException(SIN_ENTRADA);
        }

        while (!pendientes.isEmpty()) {
            Producto masCercano = null;
            double mejorDistancia = Double.MAX_VALUE;

            for (Producto candidato : pendientes) {
                double d = caminoHasta(dijkstra, actual, candidato).getWeight();
                if (d < mejorDistancia) {
                    mejorDistancia = d;
                    masCercano = candidato ;
                }
            }

            ruta.add(masCercano);
            pendientes.remove(masCercano);
            actual = masCercano.getNodo();
        }
        return ruta;
    }

    /*Funcion que devuelve el camino completo entre la entrada y los productos, incluyendo nodos de cruce */
    public List<NodoGrafo> caminoCompleto(List<Producto> rutaOrdenada){
        DijkstraShortestPath<NodoGrafo, DefaultWeightedEdge> dijkstra = new DijkstraShortestPath<>(grafo);
        List<NodoGrafo> caminoCompleto = new ArrayList<>();
        NodoGrafo actual = entrada;

        if (actual == null){
            throw new ConflictoException(SIN_ENTRADA);
        }

        caminoCompleto.add(actual);
        
        for(Producto producto : rutaOrdenada) {
            List<NodoGrafo> tramo = caminoHasta(dijkstra, actual, producto).getVertexList();
            caminoCompleto.addAll(tramo.subList(1, tramo.size()));
            actual = producto.getNodo();
        }
        
        return caminoCompleto;
    }

    /*Funcion que calcula la distancia euclidiana entre dos nodos */
    private static double distancia(NodoGrafo a, NodoGrafo b) {
        double dx = a.getX() - b.getX();
        double dy = a.getY() - b.getY();
        return Math.sqrt(dx * dx + dy * dy);
    }

    /*Camino más corto hasta el nodo de un producto; si el nodo no está conectado con el origen, avisa con un 409 */
    private static GraphPath<NodoGrafo, DefaultWeightedEdge> caminoHasta(
            DijkstraShortestPath<NodoGrafo, DefaultWeightedEdge> dijkstra, NodoGrafo desde, Producto producto) {
        GraphPath<NodoGrafo, DefaultWeightedEdge> camino = dijkstra.getPath(desde, producto.getNodo());
        if (camino == null) {
            throw new ConflictoException("No se puede calcular el camino hasta «" + producto.getNombre()
                    + "»: su zona del plano no está conectada con la entrada. Avisa a un empleado.");
        }
        return camino;
    }
    
}
