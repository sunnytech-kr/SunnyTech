package com.sunnytech.api.plantadmin.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.plantadmin.repository.PlantAdminMapper;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlantPhotoService {
  private static final int MAX_BYTES = 5 * 1024 * 1024;
  private static final int MAX_EDGE = 1600;
  private final PlantAdminMapper plants;

  public PlantPhotoService(PlantAdminMapper plants) {
    this.plants = plants;
  }

  public byte[] read(long id, boolean admin) {
    var row = plants.photo(id, admin);
    if (row == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    return row.jpeg();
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
    if (plants.lock(id) == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    plants.savePhoto(id, jpeg);
  }

  private byte[] normalize(byte[] bytes, String format) throws IOException {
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
    double scale = Math.min(1.0, (double) MAX_EDGE / Math.max(image.getWidth(), image.getHeight()));
    int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
    int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
    var clean = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    var g = clean.createGraphics();
    try {
      g.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      g.drawImage(image, 0, 0, w, h, Color.WHITE, null);
    } finally {
      g.dispose();
    }
    var output = new ByteArrayOutputStream();
    ImageIO.write(clean, "jpeg", output);
    return output.toByteArray();
  }
}
