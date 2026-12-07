package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Test control: call counters, behavior switches and reset. */
@RestController
@RequestMapping("/scenario")
public class ScenarioController {

    private final ScenarioState state;

    public ScenarioController(ScenarioState state) {
        this.state = state;
    }

    @GetMapping("/counters")
    public Map<String, Integer> counters() {
        return state.counters();
    }

    @PutMapping("/modes/{key}")
    public ResponseEntity<Void> mode(@PathVariable String key, @RequestBody String value) {
        state.mode(key, value.trim());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset")
    public ResponseEntity<Void> reset() {
        state.reset();
        return ResponseEntity.noContent().build();
    }
}
