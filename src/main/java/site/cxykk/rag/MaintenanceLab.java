package site.cxykk.rag;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/maintenance-lab")
class MaintenanceLab {
  private static final String VIEWER = MaintenanceLab.class.getName() + ".viewer";
  private final MaintenanceIndex index;

  MaintenanceLab(MaintenanceIndex index) {
    this.index = index;
  }

  @PostMapping("/start")
  ResponseEntity<Persona> start(HttpServletRequest request) throws IOException {
    var viewer = new Viewer(index.start(), Persona.EMPLOYEE);
    request.getSession().setAttribute(VIEWER, viewer);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(viewer.persona());
  }

  @PostMapping("/persona/{persona}")
  ResponseEntity<Persona> persona(HttpServletRequest request, @PathVariable Persona persona) {
    var current = viewer(request);
    request.getSession(false).setAttribute(VIEWER, new Viewer(current.run(), persona));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(persona);
  }

  @PostMapping("/revision/{revision}")
  ResponseEntity<MaintenanceIndex.Change> publish(HttpServletRequest request, @PathVariable int revision) throws IOException {
    var viewer = viewer(request);
    if (viewer.persona() != Persona.MAINTAINER) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    if (revision < 2 || revision > 3) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(index.publish(viewer.run(), revision));
  }

  @PostMapping("/search")
  ResponseEntity<List<MaintenanceIndex.Hit>> search(HttpServletRequest request, @RequestBody Query query) {
    var viewer = viewer(request);
    if (query.question() == null || query.question().isBlank() || query.question().length() > 200) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(index.search(viewer.run(), viewer.canReadFinance(), query.onlyTravel(), query.question()));
  }

  @GetMapping(value = "/source/{id}/{key}", produces = "text/plain;charset=UTF-8")
  ResponseEntity<String> source(HttpServletRequest request, @PathVariable String id, @PathVariable String key,
                                @RequestParam int revision) {
    var viewer = viewer(request);
    var source = index.source(viewer.run(), viewer.canReadFinance(), id, key, revision);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(source.chunk().title() + "\n\n" + source.chunk().content());
  }

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<Void> reject(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore()).build();
  }

  private static Viewer viewer(HttpServletRequest request) {
    var session = request.getSession(false);
    if (session == null || !(session.getAttribute(VIEWER) instanceof Viewer viewer)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
    return viewer;
  }

  enum Persona { EMPLOYEE, FINANCE, MAINTAINER }
  record Query(String question, boolean onlyTravel) {}
  private record Viewer(UUID run, Persona persona) {
    boolean canReadFinance() {
      return persona == Persona.FINANCE || persona == Persona.MAINTAINER;
    }
  }
}
