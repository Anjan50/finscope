package com.finscope.api;

import com.finscope.watch.Alert;
import com.finscope.watch.AlertService;
import com.finscope.watch.WatchlistItem;
import com.finscope.watch.WatchlistService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api")
public class WatchController {
    private final WatchlistService watchlist;
    private final AlertService alerts;

    public WatchController(WatchlistService watchlist, AlertService alerts) {
        this.watchlist = watchlist;
        this.alerts = alerts;
    }

    public record AddRequest(@NotBlank @Size(max = 16) String ticker) {}

    public record WatchedCompany(String ticker, Instant addedAt) {
        static WatchedCompany of(WatchlistItem item) {
            return new WatchedCompany(item.getTicker(), item.getAddedAt());
        }
    }

    @GetMapping("/watchlist")
    public List<WatchedCompany> watchlist() {
        return watchlist.all().stream().map(WatchedCompany::of).toList();
    }

    /** 201 when the company was added, 200 when it was already there. */
    @PostMapping("/watchlist")
    public ResponseEntity<List<WatchedCompany>> add(@Valid @RequestBody AddRequest request) {
        boolean added = watchlist.add(request.ticker());
        return ResponseEntity.status(added ? HttpStatus.CREATED : HttpStatus.OK).body(watchlist());
    }

    @DeleteMapping("/watchlist/{ticker}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String ticker) {
        watchlist.remove(ticker);
    }

    @GetMapping("/alerts")
    public List<Alert> alerts(@RequestParam(defaultValue = "false") boolean unread,
                              @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return alerts.newest(unread, limit);
    }

    @PostMapping("/alerts/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead() {
        alerts.markAllRead();
    }
}
