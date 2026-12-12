package com.github.marschall.memoryfilesystem;

import static com.github.marschall.memoryfilesystem.FileUtility.setContents;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.DELETE_ON_CLOSE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.NonReadableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.attribute.BasicFileAttributeView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FileSystemCompatibilityTest {

  private static final String DISPLAY_NAME = "native: {arguments}";

  @RegisterExtension
  final FileSystemExtension extension = new FileSystemExtension();

  private FileSystem fileSystem;

  static Stream<Boolean> useDefault() {
    return Stream.of(Boolean.TRUE, Boolean.FALSE);
  }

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

  @Target(METHOD)
  @Retention(RUNTIME)
  @ParameterizedTest(name = DISPLAY_NAME)
  @MethodSource("useDefault")
  @interface CompatibilityTest {

  }

  @CompatibilityTest
  void writeOnly(boolean useDefault) throws IOException {
    Path currentDirectory = this.getFileSystem(useDefault).getPath("");
    Path path = Files.createTempFile(currentDirectory, "task-list", ".png");
    try (SeekableByteChannel channel = Files.newByteChannel(path, WRITE)) {
      channel.position(100);
      ByteBuffer buffer = ByteBuffer.allocate(100);
      assertThrows(NonReadableChannelException.class, () -> channel.read(buffer), "should not be readable");
    } finally {
      Files.delete(path);
    }
  }

  @CompatibilityTest
  void truncate(boolean useDefault) throws IOException {
    Path currentDirectory = this.getFileSystem(useDefault).getPath("");
    Path path = Files.createTempFile(currentDirectory, "sample", ".txt");
    try {
      try (SeekableByteChannel channel = Files.newByteChannel(path, WRITE)) {
        channel.write(ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5}));
      }
      try (SeekableByteChannel channel = Files.newByteChannel(path, WRITE)) {
        assertThrows(IllegalArgumentException.class,
                () -> channel.truncate(-1L),
                "negative truncation should not be allowed");
      }
    } finally {
      Files.delete(path);
    }
  }

  @CompatibilityTest
  void viewOnNotExistingFile(boolean useDefault) throws IOException {
    Path currentDirectory = this.getFileSystem(useDefault).getPath("");
    Path notExisting = currentDirectory.resolve("not-existing.txt");
    BasicFileAttributeView view = Files.getFileAttributeView(notExisting, BasicFileAttributeView.class);
    assertNotNull(view);
    assertThrows(NoSuchFileException.class, () -> view.readAttributes(), "reading from a non-existing view should fail");
  }

  @CompatibilityTest
  void position(boolean useDefault) throws IOException {
    Path currentDirectory = this.getFileSystem(useDefault).getPath("");
    Path path = Files.createTempFile(currentDirectory, "sample", ".txt");
    try (SeekableByteChannel channel = Files.newByteChannel(path, WRITE)) {
      assertEquals(0L, channel.position());

      channel.position(5L);
      assertEquals(5L, channel.position());
      assertEquals(0, channel.size());

      ByteBuffer src = ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5});
      assertEquals(5, channel.write(src));

      assertEquals(10L, channel.position());
      assertEquals(10L, channel.size());
      assertThat(path).hasBinaryContent(new byte[] {0, 0, 0, 0, 0, 1, 2, 3, 4, 5});
    } finally {
      Files.delete(path);
    }
  }

  @CompatibilityTest
  void emptyPath(boolean useDefault) {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path path = fileSystem.getPath("");
    assertThat(path).isRelative();
    assertNull(path.getRoot());
    assertEquals(path, path.getFileName());
    assertEquals(path, path.getName(0));
    assertEquals(path, path.subpath(0, 1));
    assertEquals(1, path.getNameCount());
  }

  @CompatibilityTest
  void positionAfterTruncate(boolean useDefault) throws IOException {
    Path currentDirectory = this.getFileSystem(useDefault).getPath("");
    Path tempFile = Files.createTempFile(currentDirectory, "prefix", "suffix");
    try {
      ByteBuffer src = ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5});
      try (SeekableByteChannel channel = Files.newByteChannel(tempFile, READ, WRITE)) {
        channel.write(src);
        assertEquals(5L, channel.position());
        assertEquals(5L, channel.size());
        channel.truncate(2L);
        assertEquals(2L, channel.position());
        assertEquals(2L, channel.size());
      }
    } finally {
      Files.delete(tempFile);
    }
  }

  @Test
  void append() throws IOException {
    Path path = Files.createTempFile("sample", ".txt");
    try (SeekableByteChannel channel = Files.newByteChannel(path, APPEND)) {
      //      channel.position(channel.size());
      assertEquals(0L, channel.position());
      ByteBuffer src = ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5});
      channel.position(0L);
      channel.write(src);
      assertEquals(5L, channel.position());
      //      channel.truncate(channel.size() - 1L);
      //      channel.truncate(1L);
    } finally {
      Files.delete(path);
    }
  }

  @Test
  void appendPostion() throws IOException {
    Path path = Files.createTempFile("sample", ".txt");
    String originalContent = "0123456789";
    setContents(path, originalContent);
    try (SeekableByteChannel channel = Files.newByteChannel(path, APPEND)) {
      assertEquals(originalContent.length(), channel.position(), "position");
      byte[] appended = new byte[]{'a', 'b', 'c', 'd'};
      ByteBuffer src = ByteBuffer.wrap(appended);
      assertEquals(originalContent.length(), channel.position(), "position");
      channel.write(src);
      assertEquals(originalContent.length() + appended.length, channel.position(), "position");

      channel.truncate(0L);
      assertThat(path).isEmptyFile();
    } finally {
      Files.delete(path);
    }
  }

  @CompatibilityTest
  void appendTruncateExisting(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    Path tempFile = Files.createTempFile(target, "juint", ".txt");

    try {
      assertThrows(IllegalArgumentException.class, () -> Files.newByteChannel(tempFile, APPEND, TRUNCATE_EXISTING));
    } finally {
      Files.delete(tempFile);
    }
  }

  @CompatibilityTest
  void appendRead(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    Path tempFile = Files.createTempFile(target, "juint", ".txt");

    try {
      assertThrows(IllegalArgumentException.class, () -> Files.newByteChannel(tempFile, APPEND, READ));
    } finally {
      Files.delete(tempFile);
    }
  }

  @CompatibilityTest
  void appendDeleteOnClose(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    Path tempFile = Files.createTempFile(target, "juint", ".txt");

    try (SeekableByteChannel channel = Files.newByteChannel(tempFile, APPEND, DELETE_ON_CLOSE)) {
      // nothing
    }
    assertThat(tempFile).doesNotExist();
  }

  @CompatibilityTest
  void root(boolean useDefault) {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    for (Path root : fileSystem.getRootDirectories()) {
      assertThat(root).isAbsolute();
      assertEquals(root, root.getRoot());
      assertNull(root.getFileName());
      assertNull(root.getParent());
      assertEquals(root, root.normalize());
      assertEquals(root, root.toAbsolutePath());


      assertEquals(0, root.getNameCount());
      assertFalse(root.iterator().hasNext());
      for (int i = -1; i < 2; ++i) {
        int j = i;
        assertThrows(IllegalArgumentException.class,
                () -> root.getName(j),
                "root should not support #getName(int)");
      }
    }
  }

  @CompatibilityTest
  void regression93(boolean useDefault) {
    FileSystem fileSystem = this.getFileSystem(useDefault);

    Path child = fileSystem.getPath(".gitignore");

    PathMatcher matcher = fileSystem.getPathMatcher("glob:**/.gitignore");
    PathMatcherAssert.assertThat(matcher).doesNotMatch(child);
  }

  @CompatibilityTest
  void newDirectoryStreamFollowSymlinks(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    Path tempDirectory = Files.createTempDirectory(target, "newDirectoryStreamFollowSymlinks");
    Files.createFile(tempDirectory.resolve("a"));
    Files.createFile(tempDirectory.resolve("b"));
    Path symlink = target.resolve("symlink");
    Files.deleteIfExists(symlink);
    Files.createSymbolicLink(symlink, tempDirectory.toAbsolutePath());
    List<String> directoryEntries = new ArrayList<>(2);
    try {
      try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(symlink)) {
        for (Path directoryEntry : directoryStream) {
          assertFalse(directoryEntry.isAbsolute());
          assertTrue(directoryEntry.startsWith(symlink));
          directoryEntries.add(symlink.relativize(directoryEntry).toString());
        }
      }
      directoryEntries.sort(null);
      assertEquals(Arrays.asList("a", "b"), directoryEntries);
    } finally {
      try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(tempDirectory)) {
        for (Path directoryEntry : directoryStream) {
          Files.delete(directoryEntry);
        }
      }
      Files.delete(tempDirectory);
      Files.delete(symlink);
    }
  }

  @CompatibilityTest
  void manyDots(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    int dotDotCount = target.toAbsolutePath().getNameCount() + 1;
    String lotsOfDotDot = String.join("/", ParentReferenceList.create(dotDotCount));
    Path shouldBeRoot = target.resolve(lotsOfDotDot);
    assertThat(shouldBeRoot).exists();
    assertEquals(target.toAbsolutePath().getRoot(), shouldBeRoot.toAbsolutePath().normalize());
  }

  @CompatibilityTest
  void relativeSymlinks(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(target);
    }
    Path symlinktests = Files.createDirectory(target.resolve("symlinktests"));
    Path root = Files.createDirectory(symlinktests.resolve("root"));
    Path directory1 = Files.createDirectory(root.resolve("directory1"));
    Path directory2 = Files.createDirectory(root.resolve("directory2"));
    assertThat(directory1).exists();
    assertThat(directory2).exists();

    Path link = null;
    try {
      Path originalLinkTarget = fileSystem.getPath("root/directory1/./../directory2");
      link = Files.createSymbolicLink(symlinktests.resolve("link"), originalLinkTarget);
      Path actualLinkTarget = Files.readSymbolicLink(link);
      assertEquals(originalLinkTarget, actualLinkTarget);
      assertThat(link).exists();
      assertEquals(directory2.toAbsolutePath(), link.toRealPath());
      //      Files.delete(link);
    } finally {
      Files.deleteIfExists(directory1);
      Files.deleteIfExists(directory2);
      if (link != null) {
        Files.deleteIfExists(link);
      }
      Files.deleteIfExists(root);
      Files.deleteIfExists(symlinktests);
    }
  }

  @CompatibilityTest
  void subPath(boolean useDefault) {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path target = fileSystem.getPath("target");
    assertThrows(IllegalArgumentException.class, () -> target.subpath(0, 0));
  }

  @CompatibilityTest
  void moveWhileOpen(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path folder = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(folder);
    }
    Path originalFileName = Files.createTempFile(folder, "locked", ".txt");
    Path newFileName = folder.resolve("new_name.txt");
    try (FileChannel channel = FileChannel.open(originalFileName, WRITE)) {
      Files.move(originalFileName, newFileName);
    } finally {
      Files.deleteIfExists(originalFileName);
      Files.deleteIfExists(newFileName);
    }
  }

  @CompatibilityTest
  void moveWhileLocked(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path folder = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(folder);
    }
    Path originalFileName = Files.createTempFile(folder, "locked", ".txt");
    Path newFileName = folder.resolve("new_name.txt");
    try (FileChannel channel = FileChannel.open(originalFileName, WRITE)) {
      try (FileLock lock = channel.tryLock()) {
        assertNotNull(lock);
        Files.move(originalFileName, newFileName);
      }
    } finally {
      Files.deleteIfExists(originalFileName);
      Files.deleteIfExists(newFileName);
    }
  }

  @CompatibilityTest
  void channelAppendPositionTruncated(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path folder = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(folder);
    }
    Path appendFile = Files.createTempFile(folder, "append", ".txt");
    setContents(appendFile, "zz");

    ByteBuffer a = ByteBuffer.wrap(new byte[]{'a'});

    try (FileChannel channel = FileChannel.open(appendFile, APPEND)) {
      assertEquals(2L, channel.position(), "position after opening");
      channel.position(3L);
      assertEquals(2L, channel.position(), "position before appending");
      long written = channel.write(a);
      assertEquals(1L, written, "bytes written");
      assertEquals(3L, channel.position(), "position after appending");
      assertEquals(3L, channel.size(), "size after appending");
      assertThat(appendFile).hasContent("zza");
    } finally {
      Files.deleteIfExists(appendFile);
    }
  }

  @CompatibilityTest
  void channelAppend(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path folder = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(folder);
    }
    Path appendFile = Files.createTempFile(folder, "append", ".txt");
    setContents(appendFile, "zzzz");

    ByteBuffer a = ByteBuffer.wrap(new byte[]{'a'});
    ByteBuffer b = ByteBuffer.wrap(new byte[]{'b'});
    ByteBuffer c = ByteBuffer.wrap(new byte[]{'c'});
    ByteBuffer d = ByteBuffer.wrap(new byte[]{'d'});

    try (FileChannel channel = FileChannel.open(appendFile, APPEND)) {
      assertEquals(4L, channel.position(), "position after opening");
      long written = channel.write(new ByteBuffer[]{a, b, c, d}, 1, 2);
      assertEquals(2L, written, "bytes written");
      assertEquals(6L, channel.position(), "position after appending");
      assertEquals(6L, channel.size(), "size after appending");
      assertThat(appendFile).hasContent("zzzzbc");
    } finally {
      Files.deleteIfExists(appendFile);
    }
  }

  @CompatibilityTest
  void channelAppendResetPosition(boolean useDefault) throws IOException {
    FileSystem fileSystem = this.getFileSystem(useDefault);
    Path folder = fileSystem.getPath("target");
    if (!useDefault) {
      Files.createDirectory(folder);
    }
    Path appendFile = Files.createTempFile(folder, "append", ".txt");
    setContents(appendFile, "zzzz");

    ByteBuffer a = ByteBuffer.wrap(new byte[]{'a'});
    ByteBuffer b = ByteBuffer.wrap(new byte[]{'b'});
    ByteBuffer c = ByteBuffer.wrap(new byte[]{'c'});
    ByteBuffer d = ByteBuffer.wrap(new byte[]{'d'});

    try (FileChannel channel = FileChannel.open(appendFile, APPEND)) {
      channel.position(0L);
      assertEquals(4L, channel.position(), "position before appending");
      long written = channel.write(new ByteBuffer[]{a, b, c, d}, 1, 2);
      assertEquals(2L, written, "bytes written");
      assertEquals(6L, channel.position(), "position after appending");
      assertEquals(6L, channel.size(), "size after appending");
      assertThat(appendFile).hasContent("zzzzbc");
    } finally {
      Files.deleteIfExists(appendFile);
    }
  }

}
