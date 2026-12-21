package com.sunnytech.api.plantadmin.service;

import com.drew.imaging.jpeg.JpegMetadataReader;
import com.drew.imaging.jpeg.JpegProcessingException;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifReader;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plantadmin.repository.PlantAdminMapper;
import com.sunnytech.api.plantadmin.storage.PlantPhotoStorage;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class PlantPhotoService {
  private static final int MAX_BYTES = 5 * 1024 * 1024;
  private static final int MAX_EDGE = 1600;
  private final PlantAdminMapper plants;
  private final PlantPhotoStorage storage;
  private static final Logger log = LoggerFactory.getLogger(PlantPhotoService.class);

  public PlantPhotoService(PlantAdminMapper plants, PlantPhotoStorage storage) {
    this.plants = plants;
    this.storage = storage;
  }

  public byte[] read(long id, boolean admin) {
    var row = plants.photo(id, admin);
    if (row == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    if (row.photoUrl() == null) return null;
    try {
      return storage.read(row.photoUrl());
    } catch (RuntimeException ex) {
      throw new BusinessException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);
    }
  }

  @Transactional
  public void save(long id, String type, InputStream input) throws IOException {
    String format =
        switch (type) {
          case "image/jpeg" -> "JPEG";
          case "image/png" -> "PNG";
          default -> throw new BusinessException(ErrorCode.UNSUPPORTED_PHOTO_TYPE);
        };
    byte[] bytes = input.readNBytes(MAX_BYTES + 1);
    if (bytes.length > MAX_BYTES) throw new BusinessException(ErrorCode.PHOTO_TOO_LARGE);
    byte[] jpeg = normalize(bytes, format);
    if (id <= 0) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    String next;
    try {
      next = storage.upload(id, jpeg);
    } catch (RuntimeException ex) {
      throw new BusinessException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);
    }
    scheduleCleanup(id, next, TransactionSynchronization.STATUS_ROLLED_BACK);
    if (plants.lock(id) == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    removeAfterCommit(id);
    plants.savePhoto(id, next);
  }

  void removeAfterCommit(long id) {
    scheduleCleanup(
        id, plants.photo(id, true).photoUrl(), TransactionSynchronization.STATUS_COMMITTED);
  }

  private void scheduleCleanup(long id, String unused, int cleanupStatus) {
    if (unused == null) return;
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            // Never delete either candidate if the database outcome is uncertain.
            if (status == STATUS_UNKNOWN) {
              log.warn("Photo transaction outcome unknown for plant {}", id);
              return;
            }
            if (status != cleanupStatus) return;
            try {
              storage.delete(unused);
            } catch (RuntimeException ex) {
              log.warn("Photo cleanup failed for plant {} ({})", id, ex.getClass().getSimpleName());
            }
          }
        });
  }

  private static int jpegOrientation(byte[] bytes) {
    try {
      var metadata =
          JpegMetadataReader.readMetadata(
              new ByteArrayInputStream(bytes), List.of(new ExifReader()));
      var ifd = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
      if (ifd == null) return 1;
      Integer value = ifd.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
      return value != null && value >= 1 && value <= 8 ? value : 1;
    } catch (JpegProcessingException | IOException | RuntimeException ignored) {
      // A damaged optional EXIF segment should not invalidate a decodable JPEG.
      return 1;
    }
  }

  private static AffineTransform orientationTransform(int orientation, int w, int h) {
    return switch (orientation) {
      case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
      case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
      case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
      case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
      case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
      case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
      case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
      default -> new AffineTransform();
    };
  }

  static byte[] normalize(byte[] bytes, String format) throws IOException {
    var reader = ImageIO.getImageReadersByFormatName(format).next();
    BufferedImage image;
    try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      reader.setInput(stream, true, true);
      int width = reader.getWidth(0);
      int height = reader.getHeight(0);
      if (width < 1 || height < 1 || (long) width * height > 16_000_000) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      }
      var params = reader.getDefaultReadParam();
      int step = Math.max(1, Math.max(width, height) / MAX_EDGE);
      params.setSourceSubsampling(step, step, 0, 0);
      image = reader.read(0, params);
    } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    } finally {
      reader.dispose();
    }
    int orientation = "JPEG".equals(format) ? jpegOrientation(bytes) : 1;
    boolean swap = orientation >= 5;
    double scale = Math.min(1.0, (double) MAX_EDGE / Math.max(image.getWidth(), image.getHeight()));
    int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
    int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
    var clean = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
    var g = clean.createGraphics();
    try {
      g.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      // Apply the EXIF transform and resize in one draw without an intermediate bitmap.
      g.transform(orientationTransform(orientation, w, h));
      g.drawImage(image, 0, 0, w, h, Color.WHITE, null);
    } finally {
      g.dispose();
    }
    var output = new ByteArrayOutputStream();
    ImageIO.write(clean, "jpeg", output);
    return output.toByteArray();
  }
}
