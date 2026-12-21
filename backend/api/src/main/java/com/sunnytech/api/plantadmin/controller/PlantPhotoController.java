package com.sunnytech.api.plantadmin.controller;

import com.sunnytech.api.plantadmin.service.PlantPhotoService;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class PlantPhotoController {
  private final PlantPhotoService photos;

  PlantPhotoController(PlantPhotoService photos) {
    this.photos = photos;
  }

  @PostMapping("/api/v1/admin/plants/{plantId}/photo")
  ResponseEntity<Void> save(
      @PathVariable long plantId,
      @RequestHeader(value = "Content-Type", defaultValue = "") String type,
      InputStream input)
      throws IOException {
    photos.save(plantId, type.split(";", 2)[0].trim().toLowerCase(java.util.Locale.ROOT), input);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/api/v1/plants/{plantId}/photo")
  ResponseEntity<byte[]> read(
      @PathVariable long plantId, jakarta.servlet.http.HttpServletRequest request) {
    byte[] jpeg = photos.read(plantId, request.isUserInRole("ADMIN"));
    if (jpeg == null)
      return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    return ResponseEntity.ok()
        .contentType(MediaType.IMAGE_JPEG)
        .cacheControl(CacheControl.noStore())
        .body(jpeg);
  }
}
