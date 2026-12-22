package com.sunnytech.api.plantadmin.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.drew.imaging.jpeg.JpegMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlantPhotoServiceTest {
  private static final Color[] COLORS = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};

  @ParameterizedTest
  @CsvSource({
    "1,ABCD", "2,BADC", "3,DCBA", "4,CDAB",
    "5,ACBD", "6,CADB", "7,DBCA", "8,BDAC",
    "0,ABCD", "9,ABCD", "-1,ABCD"
  })
  void appliesOrientationAndStripsMetadata(int orientation, String expected) throws Exception {
    byte[] jpeg = fixture(orientation);
    byte[] output = PlantPhotoService.normalize(jpeg, "JPEG");
    var result = ImageIO.read(new ByteArrayInputStream(output));
    boolean swap = orientation >= 5 && orientation <= 8;
    assertThat(result.getWidth()).isEqualTo(swap ? 800 : 1600);
    assertThat(result.getHeight()).isEqualTo(swap ? 1600 : 800);
    for (int i = 0; i < 4; i++) {
      int x = result.getWidth() * (1 + 2 * (i % 2)) / 4;
      int y = result.getHeight() * (1 + 2 * (i / 2)) / 4;
      Color actual = new Color(result.getRGB(x, y));
      Color target = COLORS[expected.charAt(i) - 'A'];
      assertThat(
              Math.abs(actual.getRed() - target.getRed())
                  + Math.abs(actual.getGreen() - target.getGreen())
                  + Math.abs(actual.getBlue() - target.getBlue()))
          .isLessThan(20);
    }
    assertThat(
            JpegMetadataReader.readMetadata(new ByteArrayInputStream(output))
                .containsDirectoryOfType(ExifIFD0Directory.class))
        .isFalse();
  }

  private static byte[] fixture(int orientation) throws Exception {
    var image = new BufferedImage(1800, 900, BufferedImage.TYPE_INT_RGB);
    var g = image.createGraphics();
    try {
      for (int i = 0; i < 4; i++) {
        g.setColor(COLORS[i]);
        g.fillRect((i % 2) * 900, (i / 2) * 450, 900, 450);
      }
    } finally {
      g.dispose();
    }
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(image, "jpeg", bytes);
    byte[] jpeg = bytes.toByteArray();
    if (orientation == 0) return jpeg;
    bytes.reset();
    bytes.write(jpeg, 0, 2);
    // APP1, Exif header, little-endian TIFF IFD0 with one SHORT Orientation entry.
    bytes.write(
        HexFormat.of().parseHex("ffe1002245786966000049492a000800000001001201030001000000"));
    bytes.write(orientation);
    bytes.write(new byte[7]);
    bytes.write(jpeg, 2, jpeg.length - 2);
    byte[] tagged = bytes.toByteArray();
    if (orientation == -1) tagged[12] = 0; // Corrupt TIFF byte order, keep JPEG data intact.
    return tagged;
  }
}
