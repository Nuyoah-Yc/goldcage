import type { HttpClient, QueryParams } from './http'
import type { PageResult } from './system'

/** 已上传的文件：url 是访问地址，业务表单保存它即可；下载需要登录，用 filesApi.download 获取内容 */
export interface UploadedFile {
  id: number
  name: string
  url: string
  contentType: string
  size: number
}

/** 文件列表行：createBy 上传人账号、createTime 上传时间 */
export interface FileRow extends UploadedFile {
  createBy: string
  createTime: string
}

export function createFilesApi(client: HttpClient) {
  return {
    list: (query?: QueryParams) => client.get<PageResult<FileRow>>('/files', query),
    export: (query?: QueryParams) => client.download('/files/export', query),
    upload: (file: File) => client.upload<UploadedFile>('/files', file),
    /** 按上传返回的 url 取回文件内容 */
    download: (url: string) => client.download(`/files/${encodeURIComponent(url.slice(url.lastIndexOf('/') + 1))}`),
    remove: (id: number) => client.delete<void>(`/files/${id}`),
  }
}
