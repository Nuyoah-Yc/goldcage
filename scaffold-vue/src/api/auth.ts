import type { HttpClient } from './http'

export interface LoginRequest {
  username: string
  password: string
  /** 验证码字符与编号；后台关闭验证码时不用传 */
  captcha?: string
  captchaUuid?: string
}

/** enabled 是否需要验证码；image 图片（data URL），uuid 图片编号，关闭时为 null */
export interface CaptchaResponse {
  enabled: boolean
  uuid: string | null
  image: string | null
}

export interface LoginResponse {
  token: string
  expiresIn: number
}

export interface ChangePasswordRequest {
  oldPassword: string
  newPassword: string
}

export interface CurrentUser {
  id?: number
  username: string
  nickname: string
  deptId?: number
  deptName?: string
  roles: string[]
  permissions: string[]
  /** 系统默认外观，用户自己没选过主题时采用 */
  defaultTheme?: 'light' | 'dark' | 'auto'
}

export interface RouteItem {
  id?: number
  parentId?: number
  name: string
  routeName?: string
  routePath?: string
  path?: string
  component?: string
  icon?: string
  permission?: string
  /** 是否在导航中显示；false 时只注册路由（详情页等） */
  visible?: boolean
  children?: RouteItem[]
}

export interface RoutesResponse {
  routes: RouteItem[]
}

export function createAuthApi(client: HttpClient) {
  return {
    captcha: () => client.get<CaptchaResponse>('/auth/captcha'),
    login: (body: LoginRequest) => client.post<LoginResponse>('/auth/login', body),
    me: () => client.get<CurrentUser>('/auth/me'),
    routes: () => client.get<RoutesResponse>('/auth/routes'),
    changePassword: (body: ChangePasswordRequest) => client.put<void>('/auth/password', body),
    logout: () => client.post<void>('/auth/logout'),
  }
}
