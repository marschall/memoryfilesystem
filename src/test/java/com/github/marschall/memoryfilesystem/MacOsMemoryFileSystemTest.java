package com.github.marschall.memoryfilesystem;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.NonWritableChannelException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MacOsMemoryFileSystemTest {

  private static final String DISPLAY_NAME = "native: {0}";

  private static final String COMPOSED = "\u00C4";
  private static final String DECOMPOSED = "A\u0308";

  @RegisterExtension
  final MacOsFileSystemExtension extension = new MacOsFileSystemExtension();

  private FileSystem fileSystem;

  FileSystem getFileSystem(boolean useDefault) {
    if (this.fileSystem == null) {
      if (useDefault) {
        this.fileSystem = FileSystems.getDefault();
      } else {
        this.fileSystem = this.extension.getFileSystem();
      }
    }
    return this.fileSystem;
  }

  static List<Object[]> fileSystems() {
    String osName = (String) System.getProperties().get("os.name");
    boolean isMac = osName.startsWith("Mac");
    if (isMac) {
      return Arrays.asList(new Object[]{true},
              new Object[]{false});
    } else {
      return Collections.singletonList(new Object[]{false});
    }
  }

  @Target(METHOD)
  @Retention(RUNTIME)
  @ParameterizedTest(name = DISPLAY_NAME)
  @MethodSource("fileSystems")
  @interface CompatibilityTest {

  }

  private static boolean usesLegacyNormalization() {
    int version = Runtime.version().feature();
    if (version < 20 || version >= 26) {
      return version < 20;
    }
    String value = System.getProperty("jdk.nio.path.useNormalizationFormD", "false");
    return value.isEmpty() || "true".equalsIgnoreCase(value);
  }

  @CompatibilityTest
  void macOsNormalization(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path directory = Files.createTempDirectory(fileSystem.getPath("."), "normalization");
    Path composed = directory.resolve(COMPOSED);
    Path decomposed = directory.resolve(DECOMPOSED);
    try {
      Files.writeString(decomposed, "content");
      assertEquals("content", Files.readString(composed));
      AdditionalPathAssert.assertThat(composed).isSameFileAs(decomposed);
      assertThrows(FileAlreadyExistsException.class, () -> Files.createFile(composed));
      String expected = usesLegacyNormalization() ? COMPOSED : DECOMPOSED;
      AdditionalPathAssert.assertThat(directory).hasEntryNamed(expected);
      assertEquals(expected, composed.toRealPath().getFileName().toString());

      Files.delete(decomposed);
      Files.createFile(composed);
      AdditionalPathAssert.assertThat(directory).hasEntryNamed(COMPOSED);
      assertEquals(COMPOSED, decomposed.toRealPath().getFileName().toString());
    } finally {
      Files.deleteIfExists(decomposed);
      Files.deleteIfExists(composed);
      Files.delete(directory);
    }
  }

  @CompatibilityTest
  void macOsComparison(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path aLower = fileSystem.getPath("a");
    Path aUpper = fileSystem.getPath("A");
    assertThat(aLower).isNotEqualTo(aUpper);
    Path createdFile = null;
    try {
      createdFile = Files.createFile(aLower);
      assertThat(aLower).exists();
      assertThat(aUpper).exists();
      AdditionalPathAssert.assertThat(aLower).isSameFileAs(aUpper);
    } finally {
      if (createdFile != null) {
        Files.delete(createdFile);
      }
    }
  }


  @CompatibilityTest
  void forbiddenCharacters(boolean useDefault) {
    char c = 0;
    assertThrows(InvalidPathException.class,
            () -> this.getFileSystem(useDefault).getPath(c + ".txt"),
            "0x00 should be forbidden");
  }

  @CompatibilityTest
  void notForbiddenCharacters(boolean useDefault) throws IOException {
    for (int i = 1; i < 128; ++i) {
      char c = (char) i;
      if (c != '/') {
        Path path = this.getFileSystem(useDefault).getPath(c + ".txt");
        assertNotNull(path);
        try {
          Files.createFile(path);
        } finally {
          Files.delete(path);
        }
      }
    }
  }

  @CompatibilityTest
  void macOsPaths(boolean useDefault) {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path composed = fileSystem.getPath("/" + COMPOSED);
    Path decomposed = fileSystem.getPath("/" + DECOMPOSED);
    if (usesLegacyNormalization()) {
      assertEquals(composed, decomposed);
      assertEquals(composed.hashCode(), decomposed.hashCode());
      assertEquals(0, composed.compareTo(decomposed));
    } else {
      assertThat(composed).isNotEqualTo(decomposed);
      assertThat(composed.compareTo(decomposed)).isNotZero();
      assertEquals(DECOMPOSED, decomposed.getFileName().toString());
    }
  }

  @CompatibilityTest
  void caseInsensitivePatterns(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.extension.getFileSystem();

    Path child1 = fileSystem.getPath("child1");
    Files.createFile(child1);

    try {
      boolean found = false;
      try (DirectoryStream<Path> stream = Files.newDirectoryStream(fileSystem.getPath(""))) {
        PathMatcher regexMatcher = fileSystem.getPathMatcher("regex:CHILD.*");
        PathMatcher globMatcher = fileSystem.getPathMatcher("glob:CHILD*");
        for (Path path : stream) {
          assertTrue(regexMatcher.matches(path));
          assertTrue(globMatcher.matches(path));
          found = true;
          break;
        }
      }
      assertTrue(found);
    } finally {
      if (useDefault) {
        Files.delete(child1);
      }
    }
  }

  @CompatibilityTest
  void channelOnDirectoryReading(boolean useDefault) throws IOException {
    for (String path : new String[] {"child1", "/"}) {
      FileSystem fileSystem = this.getFileSystem(useDefault);

      Path directory = fileSystem.getPath(path);
      boolean created = false;
      if (!Files.exists(directory)) {
        Files.createDirectory(directory);
        created = true;
      }

      try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
        channel.force(true);
        assertTrue(channel.isOpen());
        assertEquals(0, channel.position());
        channel.position(1L);
        assertEquals(1L, channel.position());
        assertThrows(IOException.class, () -> channel.read(ByteBuffer.allocate(1)));
        assertThrows(NonWritableChannelException.class, () -> channel.write(ByteBuffer.allocate(1)));
        assertThrows(NonWritableChannelException.class, () -> channel.lock());
        // TODO
        //        assertThrows(OverlappingFileLockException.class, () -> channel.lock(0L, 1L, true));
        assertThrows(NonWritableChannelException.class, () -> channel.lock(0L, 1L, false));
        assertThrows(NonWritableChannelException.class, () -> channel.truncate(5L));
      } finally {
        if (created) {
          Files.delete(directory);
        }
      }
    }
  }

  @CompatibilityTest
  void channelOnDirectoryWriting(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);

    Path child1 = fileSystem.getPath("child1");
    Files.createDirectory(child1);

    try {
      assertThrows(IOException.class, () -> FileChannel.open(child1, StandardOpenOption.WRITE));
    } finally {
      if (useDefault) {
        Files.delete(child1);
      }
    }
  }

}
