module com.github.marschall.memoryfilesystem {

  exports com.github.marschall.memoryfilesystem;
  exports com.github.marschall.memoryfilesystem.memory;

  requires static jakarta.annotation;

  provides java.nio.file.spi.FileSystemProvider with com.github.marschall.memoryfilesystem.MemoryFileSystemProvider;

}